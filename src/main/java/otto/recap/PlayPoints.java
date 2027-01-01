package otto.recap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.lineup.LeagueScoring;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayByPlay.Extra;
import otto.nflverse.PlayByPlay.Kind;
import otto.nflverse.PlayByPlay.Opportunity;
import otto.nflverse.PlayByPlay.WipedTouchdown;
import otto.recap.ScoringPlay.Credit;
import otto.recap.ScoringPlay.Type;

/** Prices one week's plays for one fantasy lineup, in its league's own scoring. */
public final class PlayPoints {

    private static final int FOUR_QUARTERS = 4;
    private static final int QUARTER_SECONDS = 900;

    private final LeagueScoring scoring;
    private final Map<String, FantasyStarter> starters;
    private final Map<Key, Built> built = new LinkedHashMap<>();

    private PlayPoints(LeagueScoring scoring, Collection<FantasyStarter> lineup) {
        this.scoring = scoring;
        this.starters = lineup.stream().filter(starter -> starter.gsisId() != null)
                .collect(Collectors.toMap(FantasyStarter::gsisId, Function.identity(),
                        (first, second) -> first));
    }

    private record Key(String gameId, String playId) {
    }

    private record Moment(Integer quarter, Integer secondsLeft, Double winProbability) {
    }

    private record Thrown(int yards, boolean touchdown, boolean firstDown, Moment moment) {

        Thrown plus(Thrown other) {
            return new Thrown(yards + other.yards, touchdown || other.touchdown,
                    firstDown || other.firstDown, moment);
        }
    }

    private static final class Built {

        private Type type;
        private int yards;
        private boolean touchdown;
        private final Moment moment;
        private final List<Credit> credits = new ArrayList<>();

        Built(Moment moment) {
            this.moment = moment;
        }
    }

    /**
     * Returns the plays that gained or lost points for the lineup, most points first.
     *
     * <p>The points add up to what each player scored, less what no single play
     * holds: kneels, sacks, bonuses for a whole game, and everything a kicker or a defense
     * does.
     *
     * @param week the week the plays are from
     */
    public static List<ScoringPlay> of(PlayByPlay plays, int week,
            Collection<FantasyStarter> lineup, LeagueScoring scoring) {
        PlayPoints points = new PlayPoints(scoring, lineup);
        points.readCatchesAndRuns(plays, week);
        points.readExtras(plays, week);
        points.readIncompletions(plays, week);
        return points.ranked();
    }

    /**
     * Returns the touchdowns a penalty took back from the lineup that week, dearest
     * first. A player who scored later on the same drive lost next to nothing, so his
     * share is left out, and so is a touchdown that cost nobody else in the lineup.
     */
    public static List<LostTouchdown> lost(PlayByPlay plays, int week,
            Collection<FantasyStarter> lineup, LeagueScoring scoring) {
        PlayPoints points = new PlayPoints(scoring, lineup);
        return plays.wipedTouchdowns().stream()
                .filter(wiped -> wiped.week() == week)
                .map(points::lost).filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(LostTouchdown::points).reversed())
                .toList();
    }

    private void readCatchesAndRuns(PlayByPlay plays, int week) {
        Map<Key, Thrown> thrown = new HashMap<>();
        for (Opportunity play : plays.rows()) {
            if (play.week() != week || play.yards() == null) {
                continue;
            }
            Key key = new Key(play.gameId(), play.playId());
            boolean scored = Boolean.TRUE.equals(play.touchdown());
            boolean firstDown = Boolean.TRUE.equals(play.firstDown());
            Moment moment = moment(play.quarter(), play.halfSecondsRemaining(),
                    play.winProbability());
            boolean caught = play.kind() == Kind.TARGET;
            credit(key, moment, play.gsisId(), caught ? Type.CATCH : Type.RUN, play.yards(),
                    scored, caught ? caught(play.yards(), scored, firstDown)
                            : ran(play.yards(), scored, firstDown));
            if (caught) {
                thrown.put(key, new Thrown(play.yards(), scored, firstDown, moment));
            }
        }
        plays.extras().stream().filter(extra -> extra.week() == week
                        && extra.kind() == PlayByPlay.ExtraKind.LATERAL_CATCH)
                .forEach(extra -> thrown.computeIfPresent(key(extra), (key, first) ->
                        first.plus(new Thrown(yards(extra), scored(extra), false, null))));
        plays.dropbacks().stream().filter(play -> play.week() == week && !play.scramble())
                .forEach(play -> {
                    Key key = new Key(play.gameId(), play.playId());
                    Thrown pass = thrown.get(key);
                    if (pass != null) {
                        credit(key, pass.moment(), play.passerId(), Type.PASS, pass.yards(),
                                pass.touchdown(), threw(pass));
                    }
                });
    }

    private void readIncompletions(PlayByPlay plays, int week) {
        Set<Key> caught = plays.rows().stream()
                .filter(play -> play.week() == week && play.yards() != null)
                .map(play -> new Key(play.gameId(), play.playId())).collect(Collectors.toSet());
        plays.rows().stream().filter(play -> play.week() == week && play.yards() == null
                        && play.kind() == Kind.TARGET)
                .forEach(play -> creditIncompletion(new Key(play.gameId(), play.playId()),
                        play.gsisId(), Map.of("rec_tgt", 1.0)));
        plays.dropbacks().stream().filter(play -> play.week() == week && !play.scramble()
                        && !Boolean.TRUE.equals(play.sack())
                        && !caught.contains(new Key(play.gameId(), play.playId())))
                .forEach(play -> creditIncompletion(new Key(play.gameId(), play.playId()),
                        play.passerId(), Map.of("pass_att", 1.0, "pass_inc", 1.0)));
    }

    private void creditIncompletion(Key key, String gsisId, Map<String, Double> line) {
        FantasyStarter starter = gsisId == null ? null : starters.get(gsisId);
        if (starter != null && scoring.price(line, starter.position()).isPresent()) {
            credit(key, new Moment(null, null, null), gsisId, Type.INCOMPLETION, 0, false, line);
        }
    }

    private void readExtras(PlayByPlay plays, int week) {
        plays.extras().stream().filter(extra -> extra.week() == week).forEach(extra -> {
            Type type = switch (extra.kind()) {
                case INTERCEPTION -> Type.INTERCEPTION;
                case LOST_FUMBLE -> Type.LOST_FUMBLE;
                case TWO_POINT_PASS, TWO_POINT_CATCH, TWO_POINT_RUN -> Type.TWO_POINT;
                case LATERAL_CATCH -> Type.CATCH;
                case LATERAL_RUN -> Type.RUN;
                case RETURN_TOUCHDOWN -> Type.RETURN;
                case RECOVERY_TOUCHDOWN -> Type.RECOVERY;
            };
            Map<String, Double> line = switch (extra.kind()) {
                case INTERCEPTION -> Map.of("pass_int", 1.0);
                case LOST_FUMBLE -> Map.of("fum_lost", 1.0);
                case TWO_POINT_PASS -> Map.of("pass_2pt", 1.0);
                case TWO_POINT_CATCH -> Map.of("rec_2pt", 1.0);
                case TWO_POINT_RUN -> Map.of("rush_2pt", 1.0);
                case LATERAL_CATCH -> Map.of("rec_yd", (double) yards(extra),
                        "rec_td", scored(extra) ? 1.0 : 0.0);
                case LATERAL_RUN -> Map.of("rush_yd", (double) yards(extra),
                        "rush_td", scored(extra) ? 1.0 : 0.0);
                case RETURN_TOUCHDOWN -> Map.of("st_td", 1.0);
                case RECOVERY_TOUCHDOWN -> Map.of("fum_rec_td", 1.0);
            };
            credit(key(extra), moment(extra.quarter(), extra.secondsRemaining(),
                    extra.winProbability()), extra.gsisId(), type, yards(extra),
                    scored(extra) || type == Type.RETURN || type == Type.RECOVERY, line);
        });
    }

    private void credit(Key key, Moment moment, String gsisId, Type type, int yards,
            boolean touchdown, Map<String, Double> line) {
        FantasyStarter starter = gsisId == null ? null : starters.get(gsisId);
        if (starter == null) {
            return;
        }
        Built play = built.computeIfAbsent(key, each -> new Built(moment));
        if (play.type == null) {
            play.type = type;
            play.yards = yards;
            play.touchdown = touchdown;
        }
        Credit credit = new Credit(starter, type == Type.PASS || line.containsKey("pass_2pt")
                || line.containsKey("pass_int") || line.containsKey("pass_att"),
                scoring.price(line, starter.position()).orElse(0.0));
        if (touchdown && !play.touchdown) {
            play.type = type;
            play.yards = yards;
            play.touchdown = true;
            play.credits.addFirst(credit);
        } else {
            play.credits.add(credit);
        }
    }

    private List<ScoringPlay> ranked() {
        return built.entrySet().stream()
                .map(entry -> new ScoringPlay(entry.getKey().gameId(), entry.getKey().playId(),
                        entry.getValue().type, entry.getValue().yards,
                        entry.getValue().touchdown, entry.getValue().moment.quarter(),
                        entry.getValue().moment.secondsLeft(),
                        entry.getValue().moment.winProbability(), entry.getValue().credits))
                .filter(play -> play.points() != 0)
                .sorted(Comparator.comparingDouble(ScoringPlay::points).reversed())
                .toList();
    }

    private LostTouchdown lost(WipedTouchdown wiped) {
        FantasyStarter scorer = wiped.scoredLater() ? null : starters.get(wiped.gsisId());
        FantasyStarter passer = wiped.passerId() == null || wiped.passerScoredLater() ? null
                : starters.get(wiped.passerId());
        if (scorer == null && passer == null) {
            return null;
        }
        boolean caught = wiped.kind() == Kind.TARGET;
        double points = 0;
        if (scorer != null) {
            points += worth(scorer, caught ? caught(wiped.yards(), true, true)
                    : ran(wiped.yards(), true, true), wiped.keptYards() == null ? Map.of()
                            : caught ? caught(wiped.keptYards(), false,
                                    wiped.keptFirstDown())
                                    : ran(wiped.keptYards(), false, wiped.keptFirstDown()));
        }
        if (passer != null) {
            points += worth(passer, threw(new Thrown(wiped.yards(), true, true, null)),
                    wiped.keptYards() == null ? Map.of()
                            : threw(new Thrown(wiped.keptYards(), false,
                                    wiped.keptFirstDown(), null)));
        }
        return new LostTouchdown(scorer == null ? passer : scorer, scorer == null, points);
    }

    private double worth(FantasyStarter starter, Map<String, Double> scored,
            Map<String, Double> kept) {
        return scoring.price(scored, starter.position()).orElse(0.0)
                - scoring.price(kept, starter.position()).orElse(0.0);
    }

    private static Map<String, Double> caught(int yards, boolean touchdown, boolean firstDown) {
        Map<String, Double> line = gained("rec", yards, touchdown, firstDown);
        line.put("rec", 1.0);
        line.put("rec_tgt", 1.0);
        return line;
    }

    private static Map<String, Double> ran(int yards, boolean touchdown, boolean firstDown) {
        Map<String, Double> line = gained("rush", yards, touchdown, firstDown);
        line.put("rush_att", 1.0);
        return line;
    }

    private static Map<String, Double> threw(Thrown pass) {
        Map<String, Double> line = gained("pass", pass.yards(), pass.touchdown(),
                pass.firstDown());
        line.put("pass_att", 1.0);
        line.put("pass_cmp", 1.0);
        return line;
    }

    private static Map<String, Double> gained(String kind, int yards, boolean touchdown,
            boolean firstDown) {
        Map<String, Double> line = new HashMap<>();
        line.put(kind + "_yd", (double) yards);
        if (yards >= 40) {
            line.put("pass".equals(kind) ? "pass_cmp_40p" : kind + "_40p", 1.0);
        }
        Stream.of(40, 50).filter(length -> touchdown && yards >= length)
                .forEach(length -> line.put("%s_td_%dp".formatted(kind, length), 1.0));
        if (touchdown) {
            line.put(kind + "_td", 1.0);
        }
        if (firstDown) {
            line.put(kind + "_fd", 1.0);
        }
        return line;
    }

    private static Moment moment(Integer quarter, Integer secondsRemaining,
            Double winProbability) {
        boolean firstOfHalf = quarter != null && quarter < FOUR_QUARTERS && quarter % 2 == 1;
        return new Moment(quarter, secondsRemaining == null ? null
                : firstOfHalf ? Integer.valueOf(secondsRemaining - QUARTER_SECONDS)
                        : secondsRemaining, winProbability);
    }

    private static Key key(Extra extra) {
        return new Key(extra.gameId(), extra.playId());
    }

    private static int yards(Extra extra) {
        return extra.yards() == null ? 0 : extra.yards();
    }

    private static boolean scored(Extra extra) {
        return Boolean.TRUE.equals(extra.touchdown());
    }
}
