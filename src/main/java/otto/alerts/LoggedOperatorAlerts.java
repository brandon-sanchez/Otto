package otto.alerts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** On a laptop the operator is whoever reads the log. */
@Component
@Profile("!aws")
class LoggedOperatorAlerts implements OperatorAlerts {

    private static final Logger log = LoggerFactory.getLogger(LoggedOperatorAlerts.class);

    @Override
    public void send(String subject, String body) {
        log.warn("Operator alert: {} - {}", subject, body);
    }
}
