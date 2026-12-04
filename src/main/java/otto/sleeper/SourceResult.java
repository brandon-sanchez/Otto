package otto.sleeper;

/**
 * The typed outcome of one data-source call. A broken or drifted feed
 * yields {@link Unavailable}; it never throws into the Check pipeline.
 */
public sealed interface SourceResult<T> {

    /**
     * A value the call produced.
     *
     * @param source the source that just answered, in the same spelling
     *        an {@link Unavailable} from it carries, or null when the
     *        value did not come from a live answer (a cached copy, or a
     *        value worked out without a call). A non-null source is proof
     *        the source is up, which is how a reported outage ends.
     */
    record Ok<T>(T value, String source) implements SourceResult<T> {

        /** A value with no live answer behind it. */
        public Ok(T value) {
            this(value, null);
        }
    }

    record Unavailable<T>(String source, String reason) implements SourceResult<T> {
    }

    /**
     * Maps an ok value. An ok result the mapper returns without a source
     * keeps this one's, so a parsed answer still names where it came from.
     */
    default <R> SourceResult<R> flatMap(java.util.function.Function<T, SourceResult<R>> mapper) {
        return switch (this) {
            case Ok<T> ok -> {
                SourceResult<R> mapped = mapper.apply(ok.value());
                yield mapped instanceof Ok<R> mappedOk && mappedOk.source() == null
                        ? new Ok<>(mappedOk.value(), ok.source())
                        : mapped;
            }
            case Unavailable<T> unavailable ->
                new Unavailable<>(unavailable.source(), unavailable.reason());
        };
    }
}
