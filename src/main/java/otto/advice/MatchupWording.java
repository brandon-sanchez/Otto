package otto.advice;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import otto.format.Dot;
import otto.format.TelegramHtml;

/**
 * Holds a message's matchups to the way every message writes them: how
 * tough a matchup is in words, never as a colour, and a defense rank
 * such as "3rd against WRs" right after the {@link Dot#matchup} dot of
 * its band.
 */
public final class MatchupWording {

    /**
     * Green Bay is a team, and the red zone and anything red-hot are not
     * about a colour.
     */
    private static final Pattern COLOUR = Pattern.compile(
            "(?i)\\b(?:red(?!-|\\s+zone)|green(?!\\s+bay)|yellow|orange)\\b");

    private static final Pattern MATCHUP_WORD =
            Pattern.compile("(?i)\\b(?:matchups?|schedules?|defen[cs]es?)\\b");

    private static final Pattern SENTENCE = Pattern.compile("[.!?\\n]");

    /** A defense rank as the matchup line writes it, with whatever stands right before it. */
    private static final Pattern RANK_AGAINST = Pattern.compile(
            "(\\S*)\\s*\\b(\\d+)(?:st|nd|rd|th) against (?:QB|RB|WR|TE)s\\b");

    private MatchupWording() {
    }

    /** Returns whether some sentence of the message describes a matchup by a colour. */
    public static boolean describesByColour(String message) {
        for (String sentence : SENTENCE.split(TelegramHtml.visible(message))) {
            if (COLOUR.matcher(sentence).find() && MATCHUP_WORD.matcher(sentence).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns one failure per broken rule: a
     * matchup described by colour, and each defense rank written without
     * its own dot right before it. Empty when the message keeps both.
     */
    public static List<CheckFailure> failures(String message) {
        List<CheckFailure> failures = new ArrayList<>();
        if (describesByColour(message)) {
            failures.add(AdviceRule.MATCHUP_WORDING.broken("Never describe a matchup by a colour "
                    + "such as red or green; say how tough it is in words: tough, tricky, OK or "
                    + "easy."));
        }
        Matcher rank = RANK_AGAINST.matcher(TelegramHtml.visible(message));
        while (rank.find()) {
            String dot = Dot.matchup(Integer.parseInt(rank.group(2))).emoji();
            if (!rank.group(1).endsWith(dot)) {
                String written = rank.group().substring(rank.group(1).length()).strip();
                failures.add(AdviceRule.MATCHUP_WORDING.broken(
                        "Write \"%s\" with its matchup dot right before it: \"%s %s\"."
                                .formatted(written, dot, written)));
            }
        }
        return failures;
    }
}
