package otto.nflverse;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The contract each skill player is on, from OverTheCap by way of
 * nflverse. A player without one, such as a free agent, has no row.
 *
 * @param season the season the copy was taken in; the deals can run past it
 */
public record Contracts(
        String season,
        Instant assetUpdatedAt,
        Instant checkedAt,
        Coverage coverage,
        List<Deal> rows) implements NflverseFeed {

    /** Returns the player's contract, or empty when the file lists none for him. */
    public Optional<Deal> of(String gsisId) {
        return rows.stream().filter(deal -> deal.gsisId().equals(gsisId)).findFirst();
    }

    /**
     * One player's contract.
     *
     * @param signed the year he signed it
     * @param years the years it added, which for an extension start after
     *        the deal he was already on
     * @param guaranteedMillions the money guaranteed in millions of
     *        dollars, or null when the file doesn't say
     * @param through the last season it pays him for
     * @param entered the year he entered the NFL
     * @param traded true when he has changed teams since signing it
     */
    public record Deal(String gsisId, int signed, int years, Double guaranteedMillions,
            int through, int entered, boolean traded) {

        private static final int SEASONS_TO_FREE_AGENCY = 4;

        /** Returns true for the deal he entered the NFL on. */
        public boolean rookie() {
            return signed == entered;
        }

        /** Returns true when it added years to a deal that hadn't run out. */
        public boolean extension() {
            return !rookie() && through > signed + years - 1;
        }

        /**
         * Returns true when he will have played too few seasons by the end
         * of it to leave freely, so his team can keep him if it wants to.
         */
        public boolean teamCanKeepHim() {
            return through - entered + 1 < SEASONS_TO_FREE_AGENCY;
        }
    }
}
