package otto.infra;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.services.budgets.CfnBudget;
import software.amazon.awscdk.services.cloudwatch.Alarm;
import software.amazon.awscdk.services.cloudwatch.ComparisonOperator;
import software.amazon.awscdk.services.cloudwatch.Metric;
import software.amazon.awscdk.services.cloudwatch.TreatMissingData;
import software.amazon.awscdk.services.cloudwatch.actions.SnsAction;
import software.amazon.awscdk.services.dynamodb.Attribute;
import software.amazon.awscdk.services.dynamodb.AttributeType;
import software.amazon.awscdk.services.dynamodb.BillingMode;
import software.amazon.awscdk.services.dynamodb.PointInTimeRecoverySpecification;
import software.amazon.awscdk.services.dynamodb.Table;
import software.amazon.awscdk.services.dynamodb.TableEncryption;
import software.amazon.awscdk.services.iam.AccountRootPrincipal;
import software.amazon.awscdk.services.iam.AnyPrincipal;
import software.amazon.awscdk.services.iam.Effect;
import software.amazon.awscdk.services.iam.PolicyStatement;
import software.amazon.awscdk.services.iam.Role;
import software.amazon.awscdk.services.iam.ServicePrincipal;
import software.amazon.awscdk.services.lambda.Alias;
import software.amazon.awscdk.services.lambda.Architecture;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.FunctionUrl;
import software.amazon.awscdk.services.lambda.FunctionUrlAuthType;
import software.amazon.awscdk.services.lambda.FunctionUrlOptions;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.lambda.SnapStartConf;
import software.amazon.awscdk.services.logs.FilterPattern;
import software.amazon.awscdk.services.logs.LogGroup;
import software.amazon.awscdk.services.logs.MetricFilter;
import software.amazon.awscdk.services.logs.RetentionDays;
import software.amazon.awscdk.services.s3.BlockPublicAccess;
import software.amazon.awscdk.services.s3.Bucket;
import software.amazon.awscdk.services.s3.BucketEncryption;
import software.amazon.awscdk.services.s3.LifecycleRule;
import software.amazon.awscdk.services.s3.ObjectLockRetention;
import software.amazon.awscdk.services.scheduler.CfnSchedule;
import software.amazon.awscdk.services.sns.Topic;
import software.amazon.awscdk.services.sns.subscriptions.EmailSubscription;
import software.constructs.Construct;

/**
 * The whole assistant, in one stack.
 *
 * <p>Two entry points carry the app: a scheduled function that runs
 * the Check and the other scheduled jobs, and a webhook function behind a
 * Lambda function URL that Telegram posts to. Both are the same
 * deployable with a different handler, and both run on a published
 * version through an alias, because SnapStart restores versions and
 * never $LATEST. A third function, from the same deployable, deletes a
 * user's Decision Records when the webhook asks it to; it is the only
 * role that may.
 *
 * <p>Deliberately absent, and each for a reason: API Gateway (a
 * function URL is the whole front door one bot needs), Secrets Manager
 * (Parameter Store SecureStrings cost nothing and hold as much), RDS
 * and a VPC (there is no database and nothing private to reach),
 * ECS/Fargate and App Runner (nothing runs between Checks), SQS and
 * Step Functions (the Event Log already sequences the work), Terraform
 * and SAM (CDK in the app's own language), and a dev stage (one user,
 * one league, one place for it to run).
 */
public class OttoStack extends Stack {

    /** Built by "mvn package" in the repo root, before "cdk deploy". */
    private static final String LAMBDA_ASSET = "../target/otto-lambda.zip";

    private static final Runtime RUNTIME = Runtime.JAVA_25;
    private static final Architecture ARCHITECTURE = Architecture.ARM_64;
    private static final Number MEMORY_MB = 1024;

    /**
     * The nightly defense-versus-position build reads a season of
     * nflverse rows, which is the longest thing the assistant does. A
     * Check is seconds; the timeout is sized for the slowest job. The
     * app's Check budget for model calls, in {@code application.yml},
     * is sized to fit inside it.
     */
    private static final Duration SCHEDULED_TIMEOUT = Duration.seconds(300);

    /** A webhook answer is one model call and one message out. */
    private static final Duration WEBHOOK_TIMEOUT = Duration.seconds(60);

    private static final Duration ACCOUNT_DELETION_TIMEOUT = Duration.seconds(30);

    private static final Number ACCOUNT_DELETION_MEMORY_MB = 512;

    private static final RetentionDays LOG_RETENTION = RetentionDays.TWO_WEEKS;

    private static final String METRIC_NAMESPACE = "Otto";

    /**
     * The one object every big document but the nflverse feeds lives
     * in. The app spells this too, in {@code S3BundleBackend}, and
     * cannot share the constant across the two builds. It is here to
     * keep the bucket grant down to the keys the app writes; a drift
     * between the two shows up as a denied write on the first Check
     * after a deploy.
     */
    private static final String DOCUMENTS_KEY = "documents.json";

    /**
     * The prefix each nflverse feed is stored under as an object of its
     * own. The app spells it too, in {@code S3FeedObjects}.
     */
    private static final String FEEDS_PREFIX = "nflverse/";

    /**
     * The prefix the team-reports feed state is stored under as an
     * object of its own. The app spells it too, in
     * {@code S3FeedObjects}.
     */
    private static final String TEAM_REPORTS_PREFIX = "team-reports/";

    /**
     * The three key prefixes of the Decision Records bucket. The app
     * spells these too, in {@code DecisionRecords}; a drift shows up as
     * a denied write on the first run that saves a record.
     */
    private static final String RECORDS_PREFIX = "records/";
    private static final String ARTICLE_TEXT_PREFIX = "article-text/";
    private static final String OUTCOMES_PREFIX = "outcomes/";

    private static final int DAYS_PER_SEASON = 365;

    /** The values {@code otto.sent-waiver-board} accepts; mirrors the app's SentWaiverBoard. */
    private static final List<String> SENT_WAIVER_BOARDS = List.of("EVIDENCE", "SCORED");

    private static final Number MONTHLY_BUDGET_USD = 20;

    public OttoStack(Construct scope, String id, StackProps props) {
        super(scope, id, props);

        String parameterPath = context("parameterPath", "/otto/prod");
        String timeZone = context("timeZone", "America/Los_Angeles");
        String alertEmail = requiredContext("alertEmail");

        Bucket documents = documentsBucket();
        Table records = recordsTable();
        Bucket decisionRecords = decisionRecordsBucket(articleTextDays());

        LogGroup accountDeletionLogs = logGroup("AccountDeletionLogs");
        Function accountDeletion = accountDeletionFunction(decisionRecords, accountDeletionLogs);

        Topic alarms = alarmTopic(alertEmail);

        Map<String, String> environment = Map.of(
                "SPRING_PROFILES_ACTIVE", "aws",
                "OTTO_BUCKET", documents.getBucketName(),
                "OTTO_TABLE", records.getTableName(),
                "OTTO_RECORDS_BUCKET", decisionRecords.getBucketName(),
                "OTTO_PARAMETER_PATH", parameterPath,
                "OTTO_SENT_WAIVER_BOARD", sentWaiverBoard(),
                "OTTO_ACCOUNT_DELETION_FUNCTION", accountDeletion.getFunctionName(),
                "OTTO_ALARM_TOPIC", alarms.getTopicArn());

        LogGroup scheduledLogs = logGroup("ScheduledLogs");
        Function scheduled = appFunction("Scheduled", "otto.aws.ScheduledHandler",
                SCHEDULED_TIMEOUT, scheduledLogs, environment, scheduledConcurrency());
        Alias scheduledLive = alias("ScheduledLive", scheduled);

        LogGroup webhookLogs = logGroup("WebhookLogs");
        Function webhook = appFunction("Webhook", "otto.aws.WebhookHandler",
                WEBHOOK_TIMEOUT, webhookLogs, environment, null);
        Alias webhookLive = alias("WebhookLive", webhook);

        readWriteStorage(documents, records, scheduled);
        readWriteStorage(documents, records, webhook);
        writeDecisionRecords(decisionRecords, scheduled);
        writeDecisionRecords(decisionRecords, webhook);
        deleteDecisionRecords(decisionRecords, accountDeletion);
        accountDeletion.grantInvoke(webhook);
        guardDecisionRecords(decisionRecords, List.of(scheduled, webhook), accountDeletion);
        readSecrets(scheduled, parameterPath);
        readSecrets(webhook, parameterPath);
        // Both app functions read data sources, and an outage either one
        // meets is emailed to the operator through this topic.
        alarms.grantPublish(scheduled);
        alarms.grantPublish(webhook);

        schedules(scheduledLive, timeZone);
        FunctionUrl webhookUrl = webhookLive.addFunctionUrl(FunctionUrlOptions.builder()
                // Telegram signs nothing AWS can check. The secret token
                // it echoes is the guard, and the seam checks it.
                .authType(FunctionUrlAuthType.NONE)
                .build());

        errorAlarm(alarms, Map.of(
                "Scheduled", scheduledLogs,
                "Webhook", webhookLogs,
                "AccountDeletion", accountDeletionLogs));
        heartbeatAlarm(alarms, scheduledLogs);
        budget(alertEmail);

        CfnOutput.Builder.create(this, "WebhookUrl")
                .value(webhookUrl.getUrl())
                .description("Register this with Telegram setWebhook, with the secret token")
                .build();
        CfnOutput.Builder.create(this, "DocumentsBucket")
                .value(documents.getBucketName())
                .description("The big documents, as one object")
                .build();
        CfnOutput.Builder.create(this, "RecordsTable")
                .value(records.getTableName())
                .description("The small records, one item each")
                .build();
        CfnOutput.Builder.create(this, "DecisionRecordsBucket")
                .value(decisionRecords.getBucketName())
                .description("One immutable Decision Record per recommendation run")
                .build();
    }

    /**
     * How many scheduled runs may be in flight at once. One is what the
     * design wants: two overlapping runs read the same stored documents,
     * and the second spends a conflict retry rewriting what the first
     * had just written.
     *
     * <p>It is a context value rather than a constant because reserving
     * concurrency spends from an account-wide pool. AWS refuses a
     * reservation that would leave fewer than 10 unreserved executions,
     * and a new account is capped at 10 in total - so on a new account
     * no reservation is possible at all until the quota is raised.
     *
     * <p>Pass 0 to reserve nothing. That is not the same as reserving
     * zero, which would stop the function running; it means the function
     * draws from the shared pool like any other. The Check is then only
     * as safe as the storage layer makes it, which is safe but louder:
     * two overlapping runs both write, and the loser is refused and
     * retried on the next tick rather than corrupting anything. Both
     * runs may pay for the same model call, but an Alert goes out once:
     * the outbox takes a lease on each Alert's keys in the table, in one
     * conditional write, and only the run holding them sends.
     */
    private Number scheduledConcurrency() {
        int reserved = Integer.parseInt(context("scheduledReservedConcurrency", "1"));
        return reserved > 0 ? reserved : null;
    }

    private Bucket documentsBucket() {
        return Bucket.Builder.create(this, "Documents")
                .encryption(BucketEncryption.S3_MANAGED)
                .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
                .enforceSsl(true)
                // A season of Snapshots and the Event Log are the only
                // record of what the assistant has seen, and one object
                // holds all of it, so one bad write could take the lot.
                // Versions are what a bad write is recovered from.
                .versioned(true)
                // The object is rewritten every minute, so without this
                // the bucket would keep about 44,000 versions a month.
                // A week is long enough to notice and roll back.
                .lifecycleRules(List.of(LifecycleRule.builder()
                        .id("expire-old-versions")
                        .noncurrentVersionExpiration(Duration.days(7))
                        .abortIncompleteMultipartUploadAfter(Duration.days(1))
                        .build()))
                .removalPolicy(RemovalPolicy.RETAIN)
                .build();
    }

    /**
     * How long copied article text is kept, and how long every object
     * is locked against deletion. A context value, because the period is
     * the owner's to set; a season counts as 365 days.
     */
    private int articleTextDays() {
        String value = context("articleTextSeasons", "3");
        int seasons;
        try {
            seasons = Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(
                    "articleTextSeasons must be a whole number of seasons, not \"" + value + "\"",
                    e);
        }
        if (seasons < 1) {
            throw new IllegalStateException("articleTextSeasons must be at least 1");
        }
        return seasons * DAYS_PER_SEASON;
    }

    /**
     * Which waiver board reaches the user, from the
     * {@code sentWaiverBoard} context value: {@code EVIDENCE} or the
     * {@code SCORED} rollback. It lives in the stack, so the deploy that
     * follows every merge keeps a rollback rather than resetting it.
     */
    private String sentWaiverBoard() {
        String board = context("sentWaiverBoard", "EVIDENCE").strip();
        if (!SENT_WAIVER_BOARDS.contains(board)) {
            throw new IllegalStateException("sentWaiverBoard must be one of "
                    + String.join(", ", SENT_WAIVER_BOARDS) + ", not \"" + board + "\"");
        }
        return board;
    }

    /**
     * Decision Records, in a bucket of their own. The documents bucket
     * rewrites one object every minute and expires old versions after a
     * week; an archive of runs wants the opposite, so it gets its own
     * bucket rather than a prefix in that one.
     *
     * <p>Every object is locked in governance mode for the article-text
     * period. Compliance mode would stop anyone deleting a record before
     * then, an account deletion included; governance lets a caller
     * granted the bypass do it, and nobody else.
     *
     * <p>Copied article text expires; the facts under {@code records/}
     * and the outcome records under {@code outcomes/} never do. A
     * current article-text object expires when its lock ends, and the
     * version that expiry leaves behind goes a day later.
     * The delete marker then left alone is removed by a rule of its own,
     * since S3 refuses one rule that both expires by age and removes
     * expired delete markers.
     */
    private Bucket decisionRecordsBucket(int articleTextDays) {
        return Bucket.Builder.create(this, "DecisionRecords")
                .encryption(BucketEncryption.S3_MANAGED)
                .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
                .enforceSsl(true)
                .versioned(true)
                .objectLockEnabled(true)
                .objectLockDefaultRetention(
                        ObjectLockRetention.governance(Duration.days(articleTextDays)))
                .lifecycleRules(List.of(
                        LifecycleRule.builder()
                                .id("expire-article-text")
                                .prefix(ARTICLE_TEXT_PREFIX)
                                .expiration(Duration.days(articleTextDays))
                                .noncurrentVersionExpiration(Duration.days(1))
                                .abortIncompleteMultipartUploadAfter(Duration.days(1))
                                .build(),
                        LifecycleRule.builder()
                                .id("remove-expired-article-text-markers")
                                .prefix(ARTICLE_TEXT_PREFIX)
                                .expiredObjectDeleteMarker(true)
                                .build()))
                .removalPolicy(RemovalPolicy.RETAIN)
                .build();
    }

    private Table recordsTable() {
        return Table.Builder.create(this, "Records")
                .partitionKey(Attribute.builder()
                        .name("name")
                        .type(AttributeType.STRING)
                        .build())
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .encryption(TableEncryption.AWS_MANAGED)
                .pointInTimeRecoverySpecification(PointInTimeRecoverySpecification.builder()
                        .pointInTimeRecoveryEnabled(true)
                        .build())
                .removalPolicy(RemovalPolicy.RETAIN)
                .build();
    }

    private LogGroup logGroup(String id) {
        return LogGroup.Builder.create(this, id)
                .retention(LOG_RETENTION)
                .removalPolicy(RemovalPolicy.DESTROY)
                .build();
    }

    private Function appFunction(String id, String handler, Duration timeout,
            LogGroup logs, Map<String, String> environment, Number reservedConcurrency) {
        return Function.Builder.create(this, id)
                .reservedConcurrentExecutions(reservedConcurrency)
                .runtime(RUNTIME)
                .architecture(ARCHITECTURE)
                .handler(handler)
                .code(Code.fromAsset(LAMBDA_ASSET))
                .memorySize(MEMORY_MB)
                .timeout(timeout)
                .environment(environment)
                .logGroup(logs)
                // The Spring context is built while the class loads, so
                // the snapshot holds a started app and a restore answers
                // without paying for a start.
                .snapStart(SnapStartConf.ON_PUBLISHED_VERSIONS)
                .build();
    }

    private Function accountDeletionFunction(Bucket decisionRecords, LogGroup logs) {
        return Function.Builder.create(this, "AccountDeletion")
                .runtime(RUNTIME)
                .architecture(ARCHITECTURE)
                .handler("otto.aws.AccountDeletionHandler")
                .code(Code.fromAsset(LAMBDA_ASSET))
                .memorySize(ACCOUNT_DELETION_MEMORY_MB)
                .timeout(ACCOUNT_DELETION_TIMEOUT)
                .environment(Map.of("OTTO_RECORDS_BUCKET", decisionRecords.getBucketName()))
                .logGroup(logs)
                .build();
    }

    private Alias alias(String id, Function function) {
        return Alias.Builder.create(this, id)
                .aliasName("live")
                .version(function.getCurrentVersion())
                .build();
    }

    /**
     * The bundle, the feed objects, the team-reports state and one
     * table, and nothing else in either service. The bucket grant names
     * the keys the app writes, so a function that went wrong could not
     * fill the bucket with anything else.
     */
    private void readWriteStorage(Bucket documents, Table records, Function function) {
        documents.grantReadWrite(function, DOCUMENTS_KEY);
        documents.grantReadWrite(function, FEEDS_PREFIX + "*");
        documents.grantReadWrite(function, TEAM_REPORTS_PREFIX + "*");
        records.grantReadWriteData(function);
    }

    /**
     * {@code s3:ListBucket} is here only for what S3 answers about a
     * missing key. Without it S3 says 403 rather than 404, and article
     * text that has expired would read as an access failure instead of
     * as gone.
     */
    private void writeDecisionRecords(Bucket bucket, Function function) {
        function.addToRolePolicy(PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("s3:PutObject", "s3:GetObject"))
                .resources(List.of(
                        bucket.arnForObjects(RECORDS_PREFIX + "*"),
                        bucket.arnForObjects(ARTICLE_TEXT_PREFIX + "*"),
                        bucket.arnForObjects(OUTCOMES_PREFIX + "*")))
                .build());
        function.addToRolePolicy(PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("s3:ListBucket"))
                .resources(List.of(bucket.getBucketArn()))
                .build());
    }

    private void deleteDecisionRecords(Bucket bucket, Function function) {
        function.addToRolePolicy(PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("s3:ListBucketVersions"))
                .resources(List.of(bucket.getBucketArn()))
                .build());
        function.addToRolePolicy(PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("s3:DeleteObject", "s3:DeleteObjectVersion",
                        "s3:BypassGovernanceRetention"))
                .resources(List.of(
                        bucket.arnForObjects(RECORDS_PREFIX + "*"),
                        bucket.arnForObjects(ARTICLE_TEXT_PREFIX + "*"),
                        bucket.arnForObjects(OUTCOMES_PREFIX + "*")))
                .build());
    }

    /**
     * The bucket enforces what a record is, whatever any IAM policy in
     * the account grants, so a role given {@code s3:*} for some other
     * job still cannot read, replace or delete one.
     *
     * <p>Only the backend and the owner read or list. The owner is the
     * account root plus any ARN in the {@code recordReaderArns} context
     * value, for the IAM user or role the owner actually signs in as.
     *
     * <p>A record is only ever created: a put that does not carry
     * {@code If-None-Match} is refused, so nobody writes over a key.
     */
    private void guardDecisionRecords(Bucket bucket, List<Function> backend,
            Function accountDeletion) {
        String root = new AccountRootPrincipal().getArn();
        List<String> readers = Stream.of(
                        backend.stream().map(function -> function.getRole().getRoleArn()),
                        Stream.of(root),
                        Arrays.stream(context("recordReaderArns", "").split(","))
                                .map(String::trim)
                                .filter(arn -> !arn.isEmpty()))
                .flatMap(arns -> arns)
                .toList();
        String deleter = accountDeletion.getRole().getRoleArn();
        List<String> listers = Stream.concat(readers.stream(), Stream.of(deleter)).toList();
        bucket.addToResourcePolicy(PolicyStatement.Builder.create()
                .effect(Effect.DENY)
                .principals(List.of(new AnyPrincipal()))
                .actions(List.of("s3:GetObject*"))
                .resources(List.of(bucket.arnForObjects("*")))
                .conditions(Map.of("ArnNotLike", Map.of("aws:PrincipalArn", readers)))
                .build());
        bucket.addToResourcePolicy(PolicyStatement.Builder.create()
                .effect(Effect.DENY)
                .principals(List.of(new AnyPrincipal()))
                .actions(List.of("s3:ListBucket*"))
                .resources(List.of(bucket.getBucketArn()))
                .conditions(Map.of("ArnNotLike", Map.of("aws:PrincipalArn", listers)))
                .build());
        bucket.addToResourcePolicy(PolicyStatement.Builder.create()
                .effect(Effect.DENY)
                .principals(List.of(new AnyPrincipal()))
                .actions(List.of("s3:PutObject"))
                .resources(List.of(bucket.arnForObjects("*")))
                .conditions(Map.of("Null", Map.of("s3:if-none-match", "true")))
                .build());
        bucket.addToResourcePolicy(PolicyStatement.Builder.create()
                .effect(Effect.DENY)
                .principals(List.of(new AnyPrincipal()))
                .actions(List.of("s3:DeleteObject*", "s3:BypassGovernanceRetention"))
                .resources(List.of(bucket.arnForObjects("*")))
                .conditions(Map.of("ArnNotLike",
                        Map.of("aws:PrincipalArn", List.of(root, deleter))))
                .build());
        bucket.addToResourcePolicy(PolicyStatement.Builder.create()
                .effect(Effect.DENY)
                .principals(List.of(new AnyPrincipal()))
                .actions(List.of("s3:PutObjectRetention", "s3:PutObjectLegalHold"))
                .resources(List.of(bucket.arnForObjects("*")))
                .conditions(Map.of("ArnNotLike", Map.of("aws:PrincipalArn", List.of(root))))
                .build());
    }

    /**
     * Lets the function read every parameter under the path. The
     * parameters are SecureStrings, which CloudFormation cannot create,
     * so docs/deploy.md has the owner create each one by hand, and one
     * grant over the path covers every key without naming it.
     */
    private void readSecrets(Function function, String parameterPath) {
        function.addToRolePolicy(PolicyStatement.Builder.create()
                .effect(Effect.ALLOW)
                .actions(List.of("ssm:GetParameter", "ssm:GetParameters",
                        "ssm:GetParametersByPath"))
                // Two ARNs, and both are needed. GetParameter reads one
                // parameter and is authorized against that parameter, so
                // it needs the children. GetParametersByPath reads a path
                // and is authorized against the path itself, which is not
                // matched by the wildcard over what is under it. Granting
                // only the children passes every synth assertion and then
                // fails on the first real call.
                //
                // The partition comes from the stack rather than the
                // literal "aws", so the ARNs are built the way CDK builds
                // its own and assume no particular partition.
                .resources(List.of(
                        "arn:%s:ssm:%s:%s:parameter%s"
                                .formatted(getPartition(), getRegion(), getAccount(),
                                        parameterPath),
                        "arn:%s:ssm:%s:%s:parameter%s/*"
                                .formatted(getPartition(), getRegion(), getAccount(),
                                        parameterPath)))
                .build());
    }

    /**
     * Everything else the assistant does on a clock - the Lock Ladder, the Tuesday waiver Alert, the
     * 20-minute Done follow-up - derives from the 1-minute loop and the
     * Event Log, and has no schedule here to drift out of step with it.
     */
    private void schedules(Alias target, String timeZone) {
        Role invoker = Role.Builder.create(this, "SchedulerRole")
                .assumedBy(new ServicePrincipal("scheduler.amazonaws.com"))
                .build();
        target.grantInvoke(invoker);

        // A missed Check is not worth retrying: the next tick is the
        // retry, one minute away. The two nflverse jobs come round once
        // an hour and once a night, so a run lost to the one-at-a-time
        // limit would leave the feeds stale for that long; they retry.
        schedule("CheckSchedule", target, invoker, "rate(1 minute)", null, "check", 0);
        schedule("NflverseFeedsSchedule", target, invoker, "rate(1 hour)", null,
                "nflverse-feeds", 3);
        // After the last game of any night and before the user's morning.
        schedule("DefenseVersusPositionSchedule", target, invoker, "cron(30 3 * * ? *)",
                timeZone, "defense-versus-position", 5);
        // A lost research run is caught up by the next one ten minutes
        // later, least recently read players first, so it does not retry.
        schedule("ResearchSchedule", target, invoker, "rate(10 minutes)", null,
                "research", 0);
        // ReportWindows.SCHEDULE_PERIOD in the app mirrors this rate, and
        // a test on each side pins it.
        schedule("TeamReportsSchedule", target, invoker, "rate(5 minutes)", null,
                "team-reports", 0);
        schedule("MarketValuesSchedule", target, invoker, "rate(1 hour)", null,
                "market-values", 0);
    }

    private void schedule(String id, Alias target, Role invoker, String expression,
            String timeZone, String job, Number retries) {
        CfnSchedule.Builder builder = CfnSchedule.Builder.create(this, id)
                .flexibleTimeWindow(CfnSchedule.FlexibleTimeWindowProperty.builder()
                        .mode("OFF")
                        .build())
                .scheduleExpression(expression)
                .target(CfnSchedule.TargetProperty.builder()
                        .arn(target.getFunctionArn())
                        .roleArn(invoker.getRoleArn())
                        .input("{\"job\":\"%s\"}".formatted(job))
                        .retryPolicy(CfnSchedule.RetryPolicyProperty.builder()
                                .maximumRetryAttempts(retries)
                                .build())
                        .build());
        if (timeZone != null) {
            builder.scheduleExpressionTimezone(timeZone);
        }
        builder.build();
    }

    /**
     * Where an alarm goes: the owner's email, and nowhere else. The
     * Telegram chat carries fantasy advice only, so the app functions
     * publish data-source outages here too.
     */
    private Topic alarmTopic(String alertEmail) {
        Topic topic = Topic.Builder.create(this, "Alarms")
                .displayName("Otto alarms")
                .build();
        topic.addSubscription(new EmailSubscription(alertEmail));
        return topic;
    }

    private void errorAlarm(Topic alarms, Map<String, LogGroup> logs) {
        // Each filter is named after the log group it reads, so adding
        // or removing one never renames another's resource.
        logs.forEach((name, group) -> MetricFilter.Builder.create(this, name + "ErrorFilter")
                .logGroup(group)
                .filterPattern(FilterPattern.literal("\"ERROR\""))
                .metricNamespace(METRIC_NAMESPACE)
                .metricName("Errors")
                .metricValue("1")
                .defaultValue(0)
                .build());
        alarm("ErrorAlarm", alarms, Metric.Builder.create()
                        .namespace(METRIC_NAMESPACE)
                        .metricName("Errors")
                        .statistic("Sum")
                        .period(Duration.minutes(5))
                        .build(),
                2, ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
                TreatMissingData.NOT_BREACHING,
                "Otto logged at least two errors within five minutes");
    }

    /**
     * A Check loop that stopped is the failure the user would otherwise
     * never see: nothing errors, the assistant simply goes quiet. Every
     * Check logs one line, and missing data breaches - a function that
     * stopped being invoked logs nothing at all.
     */
    private void heartbeatAlarm(Topic alarms, LogGroup scheduledLogs) {
        MetricFilter.Builder.create(this, "HeartbeatFilter")
                .logGroup(scheduledLogs)
                .filterPattern(FilterPattern.literal("\"heartbeat check-completed\""))
                .metricNamespace(METRIC_NAMESPACE)
                .metricName("CheckCompleted")
                .metricValue("1")
                .defaultValue(0)
                .build();
        alarm("HeartbeatAlarm", alarms, Metric.Builder.create()
                        .namespace(METRIC_NAMESPACE)
                        .metricName("CheckCompleted")
                        .statistic("Sum")
                        .period(Duration.minutes(15))
                        .build(),
                1, ComparisonOperator.LESS_THAN_THRESHOLD, TreatMissingData.BREACHING,
                "The Check loop has run nothing for 15 minutes");
    }

    private void alarm(String id, Topic alarms, Metric metric, Number threshold,
            ComparisonOperator comparison, TreatMissingData missing, String description) {
        Alarm alarm = Alarm.Builder.create(this, id)
                .metric(metric)
                .threshold(threshold)
                .comparisonOperator(comparison)
                .evaluationPeriods(1)
                .treatMissingData(missing)
                .alarmDescription(description)
                .build();
        alarm.addAlarmAction(new SnsAction(alarms));
    }

    /**
     * What the whole thing is expected to cost. The assistant serves one
     * user, so a bill that climbs is a bug, not growth.
     *
     * <p>A Budget notifies and does not cap: no AWS setting stops a
     * Lambda or an S3 request by money. What bounds the spend here is
     * the reserved concurrency, the log retention and the bucket's
     * lifecycle rule. This is how the operator hears that one of the
     * three stopped working.
     */
    private void budget(String alertEmail) {
        CfnBudget.Builder.create(this, "Budget")
                .budget(CfnBudget.BudgetDataProperty.builder()
                        .budgetName("otto-monthly")
                        .budgetType("COST")
                        .timeUnit("MONTHLY")
                        .budgetLimit(CfnBudget.SpendProperty.builder()
                                .amount(MONTHLY_BUDGET_USD)
                                .unit("USD")
                                .build())
                        .build())
                .notificationsWithSubscribers(List.of(
                        budgetNotification(alertEmail, "ACTUAL", 80),
                        budgetNotification(alertEmail, "FORECASTED", 100)))
                .build();
    }

    private CfnBudget.NotificationWithSubscribersProperty budgetNotification(
            String alertEmail, String type, Number threshold) {
        return CfnBudget.NotificationWithSubscribersProperty.builder()
                .notification(CfnBudget.NotificationProperty.builder()
                        .notificationType(type)
                        .comparisonOperator("GREATER_THAN")
                        .threshold(threshold)
                        .thresholdType("PERCENTAGE")
                        .build())
                .subscribers(List.of(CfnBudget.SubscriberProperty.builder()
                        .subscriptionType("EMAIL")
                        .address(alertEmail)
                        .build()))
                .build();
    }

    private String context(String key, String fallback) {
        Object value = getNode().tryGetContext(key);
        return value == null ? fallback : value.toString();
    }

    private String requiredContext(String key) {
        Object value = getNode().tryGetContext(key);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException(
                    "Set the " + key + " context value: cdk deploy -c " + key + "=you@example.com");
        }
        return value.toString();
    }
}
