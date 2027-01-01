# How Otto is built

Otto is a fantasy football assistant that runs on AWS for one person. It follows every Sleeper league that person plays in, sends alerts to a Telegram chat, and answers questions in that chat. This page explains how the pieces fit together and why they are shaped the way they are. The decisions behind each part are recorded in [docs/adr/](adr/).

One rule shapes most of the design: **code computes every number, and the model only explains.** Projections, ranks, trade values, FAAB bids and the legal lineup moves all come from Java. A language model turns those facts into a short message. For advice, a check in code holds the message to the facts before anyone reads it.

## The big picture

Otto is one Java application deployed as three AWS Lambda functions. It reads free data sources, keeps its state in S3 and DynamoDB, and talks to the owner through a Telegram bot.

```mermaid
flowchart LR
    owner(["You, in Telegram"])
    tg["Telegram Bot API"]

    subgraph aws["AWS account"]
        sched["Scheduler<br/>runs jobs on a timer"]
        checkfn["Scheduled function<br/>Check and data jobs"]
        hookfn["Webhook function<br/>answers chat"]
        delfn["Account deletion function"]
        store[("S3 and DynamoDB<br/>state and records")]
        ssm[("Parameter Store<br/>secrets")]
        alarm["Alarms and budget<br/>email the owner"]
    end

    subgraph data["Free data sources"]
        sleeper["Sleeper API<br/>leagues, rosters, projections, news"]
        nflverse["nflverse on GitHub<br/>play-by-play, snaps, Next Gen Stats"]
        market["FantasyCalc and DynastyProcess<br/>trade-market values"]
        weather["Open-Meteo<br/>game-day weather"]
        teams["NFL team sites<br/>injury reports"]
    end

    subgraph models["Model providers, tried in order"]
        openai["OpenAI"]
        claude["Anthropic Claude"]
        gemini["Google Gemini"]
    end

    sched --> checkfn
    checkfn --> data
    hookfn --> sleeper
    checkfn --> models
    hookfn --> models
    checkfn --> store
    hookfn --> store
    hookfn --> delfn
    delfn --> store
    ssm -. read at startup .-> checkfn
    ssm -. read at startup .-> hookfn
    checkfn -- alerts --> tg
    hookfn -- replies --> tg
    tg -- messages and button taps --> hookfn
    tg <--> owner
    checkfn -. logs .-> alarm
    checkfn -. data-source outages .-> alarm
    hookfn -. data-source outages .-> alarm
```

There are two ways in:

- **The Check** runs once a minute on a schedule. It is how Otto notices things and texts you first.
- **The Ask loop** runs when you send a message or tap a button. Telegram posts the update to a Lambda function URL, and Otto answers in the chat.

Both use the same code and the same storage. Locally, one Spring Boot process does both: a timer runs the Check, Telegram is read by long polling, and state goes to JSON files under `./data` ([ADR-0007](adr/0007-local-telegram-delivery.md)).

## The Check, once a minute

The Check is a fixed pipeline. Code does every step except writing the words of an alert.

```mermaid
flowchart TD
    start(["Scheduler starts the Check"]) --> leagues["Refresh the list of followed leagues<br/>every 6 hours"]
    leagues --> each["For each followed league,<br/>a different league first each minute"]
    each --> read["Read the league from Sleeper<br/>most reads come back unchanged"]
    read --> snap["Build a snapshot of rosters,<br/>lineups, injuries and byes"]
    snap --> diff["Compare it with the last snapshot"]
    diff --> detect["Find problems<br/>illegal lineup, status change, better bench player,<br/>role slip, team injury report, watchlist, league activity"]
    detect --> gate["Drop muted, duplicate and low-confidence problems"]
    gate --> evidence["Build the evidence bundle<br/>facts, legal moves, budget, unknowns"]
    evidence --> write["Model writes the alert"]
    write --> check{"Advice Check<br/>does every fact match?"}
    check -- yes --> outbox["Outbox records it as pending"]
    check -- "no, after one retry" --> withhold["Withhold the advice"]
    outbox --> send["Send to Telegram<br/>with Done, Ignore and Mute buttons"]
    send --> record[("Save a Decision Record")]
    each --> board["If waiver claims are due tomorrow,<br/>build the waiver board"]
    each --> verify["Confirm earlier alerts were fixed"]
```

A few details matter here:

- **Problems are found in code.** Each detector looks at the snapshot or the diff and returns problems with a confidence level. A starter ruled out is a certainty. A bench player who projects higher is an estimate, so the alert gives both numbers ([ADR-0001](adr/0001-lineup-guardrail-alert-semantics.md)).
- **One problem means one message.** Problems about the same player merge. The Lock Ladder allows one alert when Otto finds the problem and one last warning in the half hour before that player's game locks. Nothing comes after lock.
- **An alert is sent once.** The outbox marks a delivery as pending before Telegram is called, and as sent after Telegram accepts it. If a Lambda dies between the two, the next Check rebuilds the alert from what is true then, and sends it, rewrites it or cancels it ([ADR-0010](adr/0010-alert-delivery-outbox.md)).
- **The model sees every fact Otto holds.** Lineup alerts and player decisions carry the `PlayerAnalytics` facts for the players the advice is about, such as usage trend, expected points and Next Gen Stats. Other bench options carry only their opponent and lead usage stat, which keeps the prompt small. If the stored facts can't be read, the alert is written without them.
- **The model has a time budget.** All model calls in one Check share 240 seconds, inside the function's 300-second timeout. A model call starts only if its whole deadline still fits. Anything left over waits for the next minute.
- **Leagues take turns.** Every league runs inside one Check. The league that goes first moves along the list each minute, so one league can't use up the model budget every time ([ADR-0012](adr/0012-follow-every-league.md)).

### The waiver board

The waiver board is the largest thing the Check builds. At 6 p.m. Pacific on the day before a league's claims run, Otto screens every free agent and collects evidence from several sources: projections, usage and its trend, efficiency, matchups, news and Sleeper's trending adds. The model ranks the candidates and proposes FAAB bids. Code checks the board, including that every bid fits inside bounds it computed from the budget you have left. The top five go out, and a **View all options** button shows the rest.

If the latest week's stats are late, the board waits. Three hours before the deadline, it fills the gap from Sleeper's stats or goes out with a note saying what is missing. Each week, Otto also builds simpler baseline boards and later scores every board on what its pickups added to your lineup, so the evidence-based board can be judged and rolled back ([ADR-0006](adr/0006-waivers-and-faab.md)).

## The Ask loop, when you send a message

A chat answer is a tool-calling loop. The model chooses from 38 tools, and each tool is Java that reads stored data and computes the answer.

```mermaid
sequenceDiagram
    actor You
    participant TG as Telegram
    participant Hook as Webhook function
    participant Pick as League picker (code)
    participant Model as Model chain
    participant Tools as Chat tools (Java)
    participant Checker as Advice Check

    You->>TG: "what are my team's weaknesses?"
    TG->>Hook: POST with secret token
    Hook->>Hook: Reject a wrong token or another chat
    Hook->>Pick: Which league is this about?
    Pick-->>Hook: The league named, the last one asked about, or ask which
    Hook->>Model: Your question, recent turns, tool list
    Model->>Tools: Call get_team_weaknesses
    Tools->>Tools: Compute position strength against every team
    Tools->>Model: Evidence bundle, write the advice from these facts only
    Model-->>Tools: Draft advice
    Tools->>Checker: Hold the draft to the evidence bundle
    Checker-->>Tools: Pass, or the failures for one retry
    Tools-->>Hook: Checked answer, sent as written
    Hook->>TG: Reply, split to fit Telegram's limit
    TG->>You: The answer
```

### How messages look

Every message goes out in Telegram's HTML mode, so bold is real bold. One send step, `TelegramHtml.normalize` in `format`, cleans every message: Markdown the model writes (`**x**`) becomes bold, other Markdown is removed, names are escaped, and only the tags Telegram supports survive, each one closed. A long message splits at Telegram's 4,096-character limit without cutting a tag, and a tag left open at the end of one part is reopened in the next. If Telegram still refuses the formatting, the same words go again as plain text.

Answers are short and scannable: what you asked comes first, one fact to a line, with at most a short line of reason. Code writes every line that carries a number, such as a rank line (`🟢 Carries per game: 4th of 79 (18.6)`), an Alert's headline (`🔴 Bucky Irving is now Out`), a trade verdict (`⚖️ Slight edge for you`) or a waiver bid (`💰 Bid $9 (range $7–12)`). The model copies those lines and adds the reason. One class, `Dot` in `format`, picks every colored dot, so a color means the same thing everywhere:

| Dot | Matchup (defense rank vs position) | League tier (N teams) | Stat rank among M | Injury |
|---|---|---|---|---|
| 🟢 | 25-32, easy | 1 to N | top quarter | never |
| 🟡 | 17-24 | N+1 to 2N | second quarter | Questionable |
| 🟠 | 9-16 | 2N+1 to 3N | third quarter | Doubtful |
| 🔴 | 1-8, tough | below 3N | bottom quarter | Out, IR, PUP, NFI, Suspended, COV, DNR |

A usage rank within one position uses 12-team fantasy tiers, capped by the player's quarter in the actual stat pool. For example, 16th of 156 RBs is yellow even though it's in the top quarter. When a rank combines positions, its dot uses the stat pool's quarters. Fantasy-point ranks still use the size of the user's league.

The Advice Check reads the visible words only, with tags and emoji removed, so formatting never fails a check or counts toward a length limit.

The tools fall into two kinds:

- **Fact tools** return computed data, such as the roster, the standings, a player's news or a league's scoring settings. The chat model reads the data and writes a short reply, which doesn't go through the Advice Check.
- **Advice tools** build an evidence bundle and have the model write the advice inside the tool, held by the Advice Check. Lineup advice, player comparisons, team weaknesses, trade offers, market values, buy-low and sell-high, player ceilings, stat answers and habits work this way. When the advice tool is the only tool the model called, Otto sends the checked text unchanged.

Some stats have no free source during the season, such as routes run or the backs and tight ends a team lines up with. Otto estimates one only when a backtest on a finished season shows the estimate is close, shows a range or nothing when it isn't, and always says it is an estimate ([ADR-0013](adr/0013-estimates-from-free-data.md)).

Code makes every start and sit call. For a lineup swap or a comparison, the model reads what `PlayerAnalytics` holds about both players and writes a short reason, which code places under the call. If the stored facts can't be read or no reason passes the Advice Check, the call goes out without one.

A trade offer carries the same facts about every player it moves, except this week's matchup, which a trade outlasts.

`AskToolNamesTest` lists every tool name, so adding or renaming a tool is a deliberate change.

### Which league a question is about

Code picks the league before the model runs, so the choice costs nothing and works when every model is down. A message that names a league ("my dynasty league") is about that league. "All my leagues" answers once per league, with the answers written at the same time on separate threads. Otherwise the question goes to the league the chat was last about, within 24 hours. If none of those apply and Otto follows more than one league, it asks which one ([ADR-0012](adr/0012-follow-every-league.md)).

The league is bound for the length of the work as a Java `ScopedValue`. Every Sleeper read and every stored document takes its league from that binding, so services don't pass a league id through every call.

## The Advice Check

The Advice Check is the step that makes "the model only explains" true. Before a model-written answer is sent, the check compares it with the evidence bundle it was written from. It checks:

- Every player name and identity.
- Every number, every rank written as an ordinal such as "3rd", and every comparison.
- The recommended move, against the list of moves code verified as legal.
- Every dollar amount, against the verified budget.
- That the advice is conditional on every fact no source supplied, such as an unknown return date.
- That every claim cites evidence that supports it.
- The voice and the length limit. For example, no confidence labels and no "lock".

A failed answer goes back to the model once, with the specific failures. If the second answer fails too, Otto rejects it. Code never patches a failed answer ([ADR-0001](adr/0001-lineup-guardrail-alert-semantics.md)).

Every recommendation run also leaves a Decision Record in S3: what Otto knew, what it computed, what the model said and what was sent. Records are written once and never replaced, so advice can be judged later against what happened.

## Model fallback

`ModelChain` is the one way Otto calls a model. It tries OpenAI, then Anthropic Claude, then Google Gemini, one at a time. A fallback provider is paid for only when every provider before it failed.

- Each provider has a circuit breaker. After three failures in a row, Otto skips that provider for five minutes, then tries one call.
- Each kind of call has a deadline: 45 seconds for a chat answer, 150 seconds for advice and 30 seconds for phrasing an alert. The chain holds back time for later providers, so one provider that hangs can't use the whole deadline.
- Every call leaves a record of its time, tokens, cost and ending, with no text from the prompt or the reply ([ADR-0015](adr/0015-model-call-traces.md)).
- When every provider fails, urgent alerts go out as plain facts that code writes. Advice that can't be checked is held back: a bench swap isn't sent, and the waiver board is replaced by a short note saying why.

## On AWS

One CDK stack in Java, [`OttoStack`](../infra/src/main/java/otto/infra/OttoStack.java), holds everything ([ADR-0008](adr/0008-aws-deployment.md)).

| Piece | What it does |
| --- | --- |
| Scheduled function | Runs the Check and the data jobs. Java 25 on arm64, 1024 MB with Java's heap capped at 512 MB, 300-second timeout, one run at a time. |
| Webhook function | Answers Telegram through a Lambda function URL. 60-second timeout. |
| Account deletion function | Deletes a user's Decision Records and traces when `/deleteaccount` is confirmed. It is the only role that can. |
| EventBridge Scheduler | The Check every minute, nflverse feeds every hour, defense-versus-position rankings every night at 3:30 a.m. Pacific, news every 10 minutes, team injury reports every 5 minutes, and market values and game-day weather every hour. |
| S3 documents bucket | Documents that grow with the season, such as snapshots, the player directory and the event log, plus the nflverse feeds. Versioned, with old versions kept for 7 days. |
| DynamoDB table | Small records, one item each, such as settings, the watchlist, the conversation, alert deliveries, the news cache, market values and game-day forecasts. Pay per request, with point-in-time recovery. |
| S3 Decision Records bucket | One record per recommendation run. Object Lock in governance mode, and writes that can only create, never replace. Copied article text expires after 3 seasons by default. |
| S3 traces bucket | How each model call went, and what chat said for 30 days ([ADR-0015](adr/0015-model-call-traces.md)). No lock and no old versions, so an expired or deleted trace is gone. |
| Parameter Store | The bot token, chat id, webhook secret and model keys, as SecureStrings read once at startup. |
| CloudWatch alarms | An error alarm on `ERROR` log lines, and a heartbeat alarm that fires if the Check stops logging for 15 minutes. Both email the owner. Logs are kept for 14 days. |
| Alarm topic | The SNS topic the alarms publish to, which emails the owner. The two main functions also publish to it when a data source goes down and when it comes back, once each per outage. They may publish to this topic and no other. A broken feed never reaches the Telegram chat. |
| AWS Budget | Emails at 80% of $20 a month spent, and when the forecast passes $20. |

Both main functions use SnapStart, which starts a function from a saved snapshot of the running app instead of booting Spring each time. SnapStart only works on a published version, so the schedules and the function URL point at a `live` alias.

The stack leaves out API Gateway, Secrets Manager, a database, a VPC, containers, queues and a dev stage. One bot needs one public endpoint, and there is one user. `OttoStackTest` asserts that each of these is absent, so adding one by accident fails a test.

## Deploy on merge

Merging to `main` is what deploys ([ADR-0009](adr/0009-deploy-on-merge.md)).

```mermaid
flowchart LR
    pr["Pull request"] --> build["GitHub Actions<br/>build the zip and run all tests"]
    build --> infra["Synthesize the stack<br/>and test the template"]
    infra --> merged{"Merged to main?"}
    merged -- no --> done(["Stop: pull requests only build"])
    merged -- yes --> oidc["Sign in to AWS with a<br/>short-lived token, no stored key"]
    oidc --> deploy["cdk deploy OttoStack<br/>with the zip the tests passed on"]
    deploy --> live(["New version goes live"])
```

- The deploy job installs the exact zip the build job tested, instead of building a new one.
- GitHub Actions holds no AWS key. It signs in through OpenID Connect to a role that trusts one repository and one branch.
- That role lives in a second stack, `OttoDeployRoleStack`, which only a person deploys. The pipeline can't widen its own permissions.
- Deploys run one at a time, so two merges close together can't race.

## How it's tested

The tests run the real application. Each scenario test boots the full Spring context and calls the same entry points production uses: the Check, the webhook and the scheduled jobs. WireMock servers stand in for Sleeper, Telegram, nflverse, the team sites, FantasyCalc, Open-Meteo and the model, replaying recorded responses. Storage goes to a fresh temporary directory, and the clock is fixed, so a test of "30 minutes before kickoff" moves the clock instead of waiting.

- `mvn test` runs about 1,700 tests in the app and makes no network calls.
- `mvn -f infra/pom.xml test` synthesizes the CDK template and checks what it promises: the schedules, the alarms, the bucket rules and the things that must be absent.
- `mvn test -Preal-model` runs about 30 scenario tests against the real model with your `OPENAI_API_KEY`. They judge the decisions and structured fields the model produced, never its wording. Each reply goes on a review sheet at `target/real-model-owner-review.md` so a person can check the voice.
- `RealModelReplayTest`, in the same suite, asks for saved answers again to compare two prompts ([guide](improving-prompts.md)). It runs only when given cases.
- The multi-league tests run a redraft league and a dynasty league side by side, and every single-league test still passes unchanged.

## What it costs

- **AWS.** The Budget alerts at $20 a month. What actually limits the spend is the one-at-a-time limit on the scheduled function, the 14-day log retention and the 7-day limit on old document versions. Most Sleeper reads in a Check return `304 Not Modified`.
- **Models.** Otto calls a model only when an alert or a waiver board is about to go out, or when you ask a question. League choice, the `/leagues` commands and the league heading are code. An alert resent after a failure reuses the text it already wrote. The main model runs with reasoning turned off, because the thinking is done in Java.
- **Data.** Every source is free. FantasyCalc and DynastyProcess are each asked at most once a day ([ADR-0011](adr/0011-player-market-values.md)). Sleeper's average draft positions come from an undocumented 3 MB file, read at most once a day and only when you ask about a draft. Open-Meteo is asked at most once an hour ([ADR-0014](adr/0014-game-day-weather.md)).

## Where things live in the code

Packages under `src/main/java/otto` are grouped by feature.

| Package | What it holds |
| --- | --- |
| `check`, `snapshot`, `events` | The Check loop, snapshots and the diff between them |
| `alerts`, `delivery`, `settings` | The detectors, alert sending, the outbox, mutes and settings |
| `ask` | The Ask loop and its 38 tools |
| `advice`, `records` | Evidence bundles, the Advice Check and Decision Records |
| `board`, `waivers`, `claims` | The waiver board, FAAB bids and claim rounds |
| `lineup`, `decisions`, `needs`, `team` | Lineup optimizing, player decisions and roster needs |
| `trade`, `offers`, `market`, `buysell`, `keeper` | Trade pricing, trade offers, market values, buy-low and sell-high, keeper costs |
| `draft` | Who to take with a draft pick, and rookies worth getting |
| `dynasty` | How long players are signed for, what the news says about their future, and what that means in dynasty and keeper leagues |
| `analytics` | Every player fact Otto holds for a week, gathered for recommendations |
| `recap` | Why a player had a bad week, and the plays that decided a fantasy matchup, priced in the league's scoring |
| `matchup`, `ceiling`, `habits` | Matchup ranks, team tendencies and line play, player ceilings and manager habits |
| `sleeper`, `nflverse`, `research`, `directory` | Data sources, the news cache and the player directory |
| `followed`, `league` | Multiple leagues and each league's rules |
| `odds` | A team's chance of making the playoffs, from playing out the rest of the season ([ADR-0016](adr/0016-playoff-odds.md)) |
| `model` | `ModelChain`, the provider fallback |
| `report` | The command that prints how each prompt version has done ([guide](improving-prompts.md)) |
| `traces` | How each model call went, what chat said, and where both are kept |
| `telegram`, `aws`, `storage`, `account` | Telegram, the Lambda handlers, storage backends and account deletion |
| `format` | Telegram HTML escaping and cleanup, and the colored dots |
