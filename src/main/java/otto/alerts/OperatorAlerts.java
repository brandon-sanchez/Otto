package otto.alerts;

/**
 * Reaches the person who runs Otto. Operator messages say what broke
 * inside the assistant, so they never go to a user's chat.
 */
public interface OperatorAlerts {

    /**
     * Sends one message to the operator.
     *
     * @param subject one short line of plain ASCII, which an email
     *        subject from the alarm topic must be
     * @throws RuntimeException when the message could not be sent
     */
    void send(String subject, String body);
}
