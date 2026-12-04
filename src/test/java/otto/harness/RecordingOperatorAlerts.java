package otto.harness;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import otto.alerts.OperatorAlerts;

/** Keeps every operator message a scenario sends, in order. */
public class RecordingOperatorAlerts implements OperatorAlerts {

    /** One operator message. */
    public record Sent(String subject, String body) {
    }

    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    private volatile RuntimeException failure;

    @Override
    public void send(String subject, String body) {
        if (failure != null) {
            throw failure;
        }
        sent.add(new Sent(subject, body));
    }

    public List<Sent> sent() {
        return List.copyOf(sent);
    }

    /** Makes every send throw until {@link #reset()}, as an SNS outage would. */
    public void failWith(RuntimeException failure) {
        this.failure = failure;
    }

    public void reset() {
        sent.clear();
        failure = null;
    }
}
