package otto.research;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.nflverse.InjuryReports.Practice;

/**
 * What a team's own report says about one player: his practice
 * participation and game status, or that he is inactive. These facts
 * are all Otto keeps from a team site; the wording it stores is its own,
 * built from them.
 *
 * @param player the player's name as the team spells it
 * @param position the position as the team lists it, which can differ
 *        from Sleeper's (a fullback Sleeper lists as a running back)
 * @param injury the injury as the team lists it; null for an inactive
 * @param practice participation by practice day, such as {@code Wed},
 *        in report order; a day he was not listed is absent
 * @param status the game status; null when the team gave none
 * @param inactive true when the team declared him inactive for the game
 */
record TeamFact(String player, String position, String injury,
        Map<String, Participation> practice, GameStatus status, boolean inactive) {

    TeamFact {
        practice = Collections.unmodifiableMap(new LinkedHashMap<>(practice));
    }

    enum Participation {
        DID_NOT_PRACTICE("did not practice", Practice.DID_NOT_PRACTICE),
        LIMITED("limited", Practice.LIMITED),
        FULL("full", Practice.FULL);

        private final String words;
        private final Practice practice;

        Participation(String words, Practice practice) {
            this.words = words;
            this.practice = practice;
        }
    }

    /**
     * The designations a game status report uses. A player certain to
     * play carries none, so there is no "probable".
     */
    enum GameStatus {
        OUT,
        DOUBTFUL,
        QUESTIONABLE
    }

    private static final String LISTED_QUESTIONABLE = "listed as questionable";

    /** Reads back what {@link #detail()} writes. */
    private static final Pattern INJURY = Pattern.compile("^Injury: (.+?)\\.(?: Practice: |$)");
    private static final Pattern LAST_PRACTICE = Pattern.compile(
            "Practice: (?:.*, )?\\w+ ([a-z ]+)\\.$");

    /** Returns whether a kept injury report says the team called him Questionable. */
    static boolean saysQuestionable(ResearchItem report) {
        return report.headline().endsWith(LISTED_QUESTIONABLE);
    }

    /** Returns the injury in a detail {@link #detail()} wrote; empty when it holds none. */
    static Optional<String> injuryIn(String detail) {
        return firstGroup(INJURY, detail);
    }

    /** Returns the last day's practice in a detail {@link #detail()} wrote. */
    static Optional<Practice> lastPracticeIn(String detail) {
        return firstGroup(LAST_PRACTICE, detail).flatMap(words -> Stream.of(Participation.values())
                .filter(participation -> participation.words.equals(words))
                .map(participation -> participation.practice)
                .findFirst());
    }

    private static Optional<String> firstGroup(Pattern pattern, String detail) {
        return Optional.ofNullable(detail).map(pattern::matcher).filter(Matcher::find)
                .map(found -> found.group(1));
    }

    static TeamFact inactive(String player, String position) {
        return new TeamFact(player, position, null, Map.of(), null, true);
    }

    boolean reportsSomething() {
        return inactive || status != null || !practice.isEmpty();
    }

    Optional<GameStatus> gameStatus() {
        return Optional.ofNullable(status);
    }

    /**
     * Returns the fact as one headline.
     *
     * @param teamName the team as a message names it, such as "Chiefs"
     * @param week the week label, such as "Week 10"
     */
    String headline(String teamName, String week) {
        if (inactive) {
            return "%s inactives, %s: %s declared inactive".formatted(teamName, week, player);
        }
        String what = gameStatus().map(designation -> switch (designation) {
            case OUT -> "ruled out";
            case DOUBTFUL -> "listed as doubtful";
            case QUESTIONABLE -> LISTED_QUESTIONABLE;
        }).orElse("practice participation");
        return "%s injury report, %s: %s %s".formatted(teamName, week, player, what);
    }

    /** The injury and each day's participation, null for an inactive. */
    String detail() {
        if (inactive) {
            return null;
        }
        StringBuilder detail = new StringBuilder();
        if (injury != null && !injury.isBlank()) {
            detail.append("Injury: ").append(injury).append('.');
        }
        if (!practice.isEmpty()) {
            if (!detail.isEmpty()) {
                detail.append(' ');
            }
            detail.append("Practice: ").append(practice.entrySet().stream()
                    .map(day -> day.getKey() + " " + day.getValue().words)
                    .collect(Collectors.joining(", "))).append('.');
        }
        return detail.isEmpty() ? null : detail.toString();
    }
}
