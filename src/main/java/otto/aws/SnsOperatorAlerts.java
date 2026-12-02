package otto.aws;

import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.PublishRequest;

import otto.alerts.OperatorAlerts;

/**
 * Publishes operator messages to the stack's alarm topic, which emails
 * the owner. The functions may publish to that one topic and no other.
 */
public class SnsOperatorAlerts implements OperatorAlerts {

    private final SnsClient sns;
    private final String topicArn;

    public SnsOperatorAlerts(SnsClient sns, String topicArn) {
        this.sns = sns;
        this.topicArn = topicArn;
    }

    /** Side effects: one SNS publish, which sends an email. */
    @Override
    public void send(String subject, String body) {
        sns.publish(PublishRequest.builder()
                .topicArn(topicArn)
                .subject(subject)
                .message(body)
                .build());
    }
}
