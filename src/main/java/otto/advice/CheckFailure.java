package otto.advice;

/**
 * One rule an answer broke.
 *
 * @param message what was wrong, written for the model; it can quote the
 *        answer, so only {@link AdviceRule#code} is safe to keep where no
 *        answer text may be
 */
public record CheckFailure(AdviceRule rule, String message) {
}
