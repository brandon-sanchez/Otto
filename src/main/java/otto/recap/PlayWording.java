package otto.recap;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import otto.format.TelegramHtml;
import otto.recap.ScoringPlay.Credit;
import otto.recap.ScoringPlay.Type;

/** Says one play in words: as a sentence, as something a player owns, or as a list line. */
final class PlayWording {

    private static final Set<String> SUFFIXES = Set.of("Jr.", "Sr.", "II", "III", "IV", "V");
    private static final int FINAL_MINUTES = 300;
    private static final List<String> QUARTERS = List.of("first", "second", "third", "fourth");

    private PlayWording() {
    }

    /** Returns what happened and when, such as "DJ Moore caught a 46-yard touchdown". */
    static String sentence(ScoringPlay play) {
        String who = name(first(play));
        String what = switch (play.type()) {
            case CATCH -> passer(play) == null
                    ? "%s caught %s".formatted(who, a(play, "touchdown", "pass"))
                    : "%s threw %s %s".formatted(name(passer(play)), who,
                            a(play, "touchdown", "pass"));
            case PASS -> "%s threw %s".formatted(who, a(play, "touchdown", "pass"));
            case RUN -> play.touchdown() ? "%s ran for %s".formatted(who, a(play, "touchdown", ""))
                    : "%s ran for %d %s".formatted(who, play.yards(),
                            play.yards() == 1 ? "yard" : "yards");
            case RETURN -> who + " returned a kick for a touchdown";
            case RECOVERY -> who + " recovered a fumble for a touchdown";
            case TWO_POINT -> who + " scored on a two-point try";
            case INTERCEPTION -> who + " threw an interception";
            case INCOMPLETION -> first(play).passer() ? who + " threw an incomplete pass"
                    : who + " didn't catch a pass";
            case LOST_FUMBLE -> who + " lost a fumble";
        };
        return what + when(play);
    }

    /** Returns the play as his, such as "DJ Moore's 46-yard touchdown". */
    static String owned(ScoringPlay play) {
        Credit owner = passer(play) == null ? first(play) : passer(play);
        String who = name(owner);
        String what = switch (play.type()) {
            case CATCH -> play.touchdown() ? length(play) + " touchdown"
                    : length(play) + (passer(play) == null ? " catch" : " pass");
            case PASS -> length(play) + (play.touchdown() ? " touchdown pass" : " pass");
            case RUN -> length(play) + (play.touchdown() ? " touchdown run" : " run");
            case RETURN -> "return touchdown";
            case RECOVERY -> "fumble recovery touchdown";
            case TWO_POINT -> "two-point try";
            case INTERCEPTION -> "interception";
            case INCOMPLETION -> "incomplete pass";
            case LOST_FUMBLE -> "lost fumble";
        };
        return possessive(who) + " " + what
                + (play.type() == Type.CATCH && passer(play) != null
                        ? " to " + name(first(play)) : "");
    }

    static String possessive(String name) {
        return name + (name.endsWith("s") ? "'" : "'s");
    }

    /** Returns the play as a list line, such as "Moore, 46-yard TD: 11.6". */
    static String line(ScoringPlay play, List<ScoringPlay> listed) {
        String who = shortName(first(play), listed);
        String what = switch (play.type()) {
            case CATCH -> length(play) + (play.touchdown() ? " TD" : " catch");
            case PASS -> length(play) + (play.touchdown() ? " TD pass" : " pass");
            case RUN -> length(play) + (play.touchdown() ? " TD" : " run");
            case RETURN -> "return TD";
            case RECOVERY -> "fumble recovery TD";
            case TWO_POINT -> "two-point try";
            case INTERCEPTION -> "interception";
            case INCOMPLETION -> "incomplete pass";
            case LOST_FUMBLE -> "lost fumble";
        };
        return "%s, %s: %.1f".formatted(play.type() == Type.CATCH && passer(play) != null
                ? "%s to %s".formatted(shortName(passer(play), listed), who) : who, what,
                play.points());
    }

    /** Returns the last name of the play's player, or the full one when two share it. */
    static String shortName(ScoringPlay play, List<ScoringPlay> listed) {
        return shortName(first(play), listed);
    }

    private static String shortName(Credit credit, List<ScoringPlay> listed) {
        String last = lastName(credit.starter().name());
        boolean shared = listed.stream().flatMap(play -> play.credits().stream())
                .map(each -> each.starter().name()).distinct()
                .filter(name -> lastName(name).equals(last)).count() > 1;
        return shared ? name(credit) : TelegramHtml.escape(last);
    }

    private static String lastName(String name) {
        List<String> words = Arrays.stream(name.trim().split("\\s+"))
                .filter(word -> !SUFFIXES.contains(word)).toList();
        return words.size() < 2 ? name : String.join(" ", words.subList(1, words.size()));
    }

    private static String name(Credit credit) {
        return TelegramHtml.escape(credit.starter().name());
    }

    private static Credit first(ScoringPlay play) {
        return play.credits().getFirst();
    }

    private static Credit passer(ScoringPlay play) {
        return play.credits().size() < 2 ? null : play.credits().stream().skip(1)
                .filter(Credit::passer).findFirst().orElse(null);
    }

    private static String a(ScoringPlay play, String scored, String otherwise) {
        boolean vowel = play.yards() == 8 || play.yards() == 11 || play.yards() == 18
                || play.yards() / 10 == 8;
        return (vowel ? "an " : "a ") + length(play) + " "
                + (play.touchdown() ? scored : otherwise);
    }

    private static String length(ScoringPlay play) {
        return play.yards() < 1 ? "short" : play.yards() + "-yard";
    }

    private static String when(ScoringPlay play) {
        if (play.quarter() == null) {
            return "";
        }
        if (play.quarter() > QUARTERS.size()) {
            return " in overtime";
        }
        Integer left = play.secondsLeft();
        if (play.quarter() == QUARTERS.size() && left != null && left <= FINAL_MINUTES) {
            return left >= 60 ? " with %d:%02d left".formatted(left / 60, left % 60)
                    : " with %d %s left".formatted(left, left == 1 ? "second" : "seconds");
        }
        return " in the %s quarter".formatted(QUARTERS.get(play.quarter() - 1));
    }
}
