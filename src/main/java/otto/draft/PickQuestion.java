package otto.draft;

import java.util.List;
import java.util.Optional;

/**
 * A question about one draft pick.
 *
 * @param pick the pick in the user's words, as {@link PickWords} reads them, such
 *        as "1.05", "3rd pick" or "early 1st"; empty for his next pick
 * @param position the position he asked about, one of QB, RB, WR and TE
 * @param tradedBack true when he asks what changes if he moves to the pick
 */
public record PickQuestion(Optional<String> pick, Optional<String> position,
        boolean tradedBack) {

    /**
     * Answers a question about a pick in another year's draft, whose players
     * can't be named; empty when the question is about this draft.
     *
     * @param nextYear the year of the draft "next year" means
     */
    Optional<DraftNote> aboutAnotherYear(int draftYear, int nextYear) {
        return pick.flatMap(words -> PickWords.year(words, nextYear))
                .filter(named -> named != draftYear)
                .map(named -> DraftReplies.anotherYear(named, draftYear));
    }

    /** Returns the needs to plan for: the position he asked about stands in for all of them. */
    List<Need> needs(List<Need> needs) {
        return position.map(asked -> List.of(needs.stream()
                .filter(need -> need.position().equals(asked)).findFirst()
                .orElseGet(() -> new Need(asked, new Need.Reason.Wanted())))).orElse(needs);
    }
}
