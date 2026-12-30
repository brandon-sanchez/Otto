package otto.traces;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The user's word that one chat answer did not help. The trace finds
 * the {@link ChatText} it is about, and the league tells them apart when
 * one question was answered for several.
 *
 * @param leagueId the league the answer was sent for; null when it was
 *        sent for none
 * @param at when the user said so
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Unhelpful(String traceId, String leagueId, Instant at) {
}
