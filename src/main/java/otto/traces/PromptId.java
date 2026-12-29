package otto.traces;

/**
 * Which prompt a model call was made under.
 *
 * @param name the prompt, such as {@code waiver-board}
 * @param version changes whenever the prompt's instructions do
 */
public record PromptId(String name, String version) {
}
