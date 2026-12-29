package otto.analytics;

import otto.advice.EvidenceItem;

/**
 * One thing Otto has read about a player for a week's recommendation: a
 * known figure with its source and age, or a gap with its reason. A gap
 * is never a zero.
 */
public sealed interface PlayerFact {

    Kind kind();

    /**
     * What a fact tells about a player, in the order his evidence lists it.
     */
    enum Kind {
        USAGE("usage"),
        ESTIMATE("roleEstimates"),
        TREND("usageTrend"),
        EFFICIENCY("efficiency"),
        EXPECTED_POINTS("expectedPoints"),
        NEXT_GEN("nextGenStats"),
        FTN_CHARTING("ftnCharting"),
        MATCHUP("matchup"),
        GAME("bettingLine"),
        WEATHER("gameWeather"),
        SCHEDULE("restOfSeasonSchedule");

        private final String everything;

        Kind(String everything) {
            this.everything = everything;
        }
    }

    /**
     * A figure a stored source holds.
     *
     * @param item the figure in plain words, with its source, when that
     *        source published it and when Otto read it
     */
    record Known(Kind kind, EvidenceItem item) implements PlayerFact {
    }

    /**
     * A figure no stored source supplies.
     *
     * @param missing what is missing, as evidence names it; each gap a
     *        player has is named differently
     * @param reason why, in words fit for the model to repeat
     */
    record Unknown(Kind kind, String missing, String reason) implements PlayerFact {

        /** Every fact of the kind is missing. */
        public Unknown(Kind kind, String reason) {
            this(kind, kind.everything, reason);
        }
    }
}
