package otto.advice;

/**
 * The words every prompt and tool description uses for which way a rank
 * runs and what its tone means, so the advice, the waiver board and the
 * chat never describe a rank differently. They match the "rankMeaning"
 * and "matchup" facts the matchup evidence writes.
 */
public final class RankConvention {

    /** Which way rank 1 runs, in the analyst's convention. */
    public static final String DIRECTION = """
            Ranks follow the analyst's convention: among defenses 1st is the toughest \
            matchup and the last the easiest, for a remaining schedule 1st is the hardest, \
            and for a player's own stat or a team's pass rate 1st is the most.""";

    /**
     * How a rank's meaning for the fantasy player is written: in words,
     * the opponent named, and a defense or schedule rank shown with its
     * matchup dot. {@link MatchupWording} holds the answer to it.
     */
    public static final String TONE = """
            A rank's "matchup" says in words what it means for the fantasy player: how \
            tough a matchup or remaining schedule is (tough, tricky, OK or easy), or whether \
            his own stat is good or bad news. Use those words and never describe a matchup \
            by a colour. When you mention a defense or schedule rank, name the opponent and \
            copy the item's "line" exactly, its dot included, as in "he faces a tough \
            matchup with Denver this week: 🔴 <b>1st</b> against WRs".""";

    /** How advice writes and weighs ranked and last-season evidence. */
    public static final String ADVICE_RULES = """
            Write a rank exactly as the evidence writes it, such as 3rd or 5th from the \
            bottom, never as #3, and cite the item it comes from. """ + DIRECTION + """
             Read which way a rank runs from the item's "rankMeaning" and whom it runs \
            over from its "population". """ + TONE + """

            A fact whose "weeks" says last season is last season's: say so, and give it \
            less weight the more completed weeks of this season its "seasonProgress" names.
            """;

    private RankConvention() {
    }
}
