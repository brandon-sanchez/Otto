package otto.matchup;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;
import otto.nflverse.Schedule;
import otto.nflverse.SnapCounts;

/**
 * Estimates how often each team uses each personnel grouping this season, and
 * what a pass catcher's share of the snaps says about the groupings he plays
 * in.
 *
 * <p>A team's mix comes from how each game's snaps were split between its
 * receivers, tight ends, backs and fullbacks. A game counts half as much as one
 * four games later. The games counted start over at a new head coach's first
 * game, and after a sharp change in the mix.
 */
public final class PersonnelEstimates {

    private static final int FEWEST_GAMES = 3;

    private static final double GAMES_TO_HALF_WEIGHT = 4;

    /**
     * In every complete game from 2023 to 2025, the five players beside the
     * quarterback and five linemen filled at least this many places.
     */
    private static final double FEWEST_PLACES_FILLED = 4;

    private static final double SHARP_MOVE = 0.20;
    private static final double SHARP_NOISE_RATIO = 3;

    /**
     * Each grouping's least-squares weights on a game's summed snap shares by
     * position, fitted on 2023 and 2024 participation data.
     */
    private enum Fit {
        ELEVEN(-1.122, 0.680, 0.046, -0.046, -0.134),
        TWELVE(-0.381, -0.010, 0.474, 0.001, -0.084),
        TWENTY_ONE(-0.861, 0.062, 0.033, 0.660, 0.756),
        TWO_TIGHT_ENDS(-0.598, -0.003, 0.649, 0.007, -0.102);

        private final double base;
        private final double receivers;
        private final double tightEnds;
        private final double backs;
        private final double fullbacks;

        Fit(double base, double receivers, double tightEnds, double backs, double fullbacks) {
            this.base = base;
            this.receivers = receivers;
            this.tightEnds = tightEnds;
            this.backs = backs;
            this.fullbacks = fullbacks;
        }

        double rate(Map<String, Double> shares) {
            return Math.clamp(base + receivers * shares.getOrDefault("WR", 0.0)
                    + tightEnds * shares.getOrDefault("TE", 0.0)
                    + backs * shares.getOrDefault("RB", 0.0)
                    + fullbacks * shares.getOrDefault("FB", 0.0), 0, 1);
        }
    }

    /**
     * The estimated share of a team's plays, from 0 to 1, run from each
     * grouping.
     *
     * @param eleven one back, one tight end and three receivers
     * @param twelve one back, two tight ends and two receivers
     * @param twentyOne two backs, one tight end and two receivers
     * @param twoTightEnds one back and two or three tight ends
     * @param extraLineman six or more linemen
     */
    public record Mix(double eleven, double twelve, double twentyOne, double twoTightEnds,
            double extraLineman) {

        private static Mix of(Map<String, Double> shares) {
            double places = shares.entrySet().stream()
                    .filter(share -> !share.getKey().equals("QB"))
                    .mapToDouble(Map.Entry::getValue).sum();
            return new Mix(Fit.ELEVEN.rate(shares), Fit.TWELVE.rate(shares),
                    Fit.TWENTY_ONE.rate(shares), Fit.TWO_TIGHT_ENDS.rate(shares),
                    Math.clamp(5 - places, 0, 1));
        }

        private static Mix average(List<TeamGame> games) {
            return new Mix(average(games, Mix::eleven), average(games, Mix::twelve),
                    average(games, Mix::twentyOne), average(games, Mix::twoTightEnds),
                    average(games, Mix::extraLineman));
        }

        private static double average(List<TeamGame> games, ToDoubleFunction<Mix> rate) {
            double total = 0;
            double weights = 0;
            for (int game = 0; game < games.size(); game++) {
                double weight = games.get(game).snaps()
                        * Math.pow(0.5, (games.size() - 1 - game) / GAMES_TO_HALF_WEIGHT);
                total += weight * rate.applyAsDouble(games.get(game).mix());
                weights += weight;
            }
            return total / weights;
        }
    }

    /** What a player's share of the snaps says about the groupings he plays in. */
    public enum Role {
        /** A receiver on the field for at least half the plays in 12 personnel. */
        STAYS_ON_FOR_TWO_TIGHT_ENDS,
        /** A receiver off the field for at least half the plays in 12 personnel. */
        COMES_OFF_FOR_TWO_TIGHT_ENDS,
        /** A tight end on the field for at least half the plays, alone or beside a second one. */
        PLAYS_WITH_ONE_OR_TWO_TIGHT_ENDS,
        /** His share of the snaps doesn't settle it. */
        UNCLEAR;

        /** Each cut held for nine in ten players of 2025, over four games and over the season. */
        private static Role of(Position position, double snapShare) {
            return switch (position) {
                case WR -> snapShare >= 0.85 ? STAYS_ON_FOR_TWO_TIGHT_ENDS
                        : snapShare < 0.55 ? COMES_OFF_FOR_TWO_TIGHT_ENDS : UNCLEAR;
                case TE -> snapShare >= 0.75 ? PLAYS_WITH_ONE_OR_TWO_TIGHT_ENDS : UNCLEAR;
                case QB, RB -> UNCLEAR;
            };
        }
    }

    /** Why the games counted start later than the season did. */
    public sealed interface Restart {

        /** @param week his first game as the team's head coach */
        record NewCoach(String name, int week) implements Restart {
        }

        /**
         * @param before the mix in the games ahead of the change
         * @param beforeWeeks the weeks of those games, oldest first
         */
        record Shift(Mix before, List<Integer> beforeWeeks) implements Restart {

            public Shift {
                beforeWeeks = List.copyOf(beforeWeeks);
            }
        }
    }

    public sealed interface Estimate {

        /**
         * @param weeks the weeks counted, oldest first
         * @param leagueTwoTightEnds the whole league's rate this season,
         *        to compare {@link Mix#twoTightEnds} with
         * @param restart empty when every game of the season counts
         * @param snapShare his share of his team's snaps over the counted
         *        games he played, from 0 to 1
         */
        record Shown(List<Integer> weeks, Mix mix, double leagueTwoTightEnds,
                Optional<Restart> restart, Role role, double snapShare) implements Estimate {

            public Shown {
                weeks = List.copyOf(weeks);
            }
        }

        /** @param reason why there is none, in words fit for the model to repeat */
        record Hidden(String reason) implements Estimate {
        }
    }

    private record TeamGame(int week, int snaps, Mix mix) {
    }

    private record Counted(List<TeamGame> games, Optional<Restart> restart) {
    }

    private final Map<String, List<TeamGame>> games;
    private final Optional<Schedule> schedule;
    private final String season;
    private final boolean priorSeasonFinal;
    private final double leagueTwoTightEnds;

    private PersonnelEstimates(SnapCounts snaps, Optional<Schedule> schedule) {
        this.games = teamGames(snaps.rows());
        this.schedule = schedule;
        this.season = snaps.season();
        this.priorSeasonFinal = snaps.priorSeasonFinal();
        this.leagueTwoTightEnds = games.values().stream().flatMap(List::stream)
                .mapToDouble(game -> game.mix().twoTightEnds()).average().orElse(0);
    }

    static Optional<PersonnelEstimates> from(NflverseStore store) {
        return store.snapCounts().filter(SnapCounts::listsEveryBack)
                .map(snaps -> new PersonnelEstimates(snaps, store.schedule()));
    }

    private static Map<String, List<TeamGame>> teamGames(List<SnapCounts.SnapLine> rows) {
        record TeamWeek(String team, int week) {
        }
        Map<TeamWeek, List<SnapCounts.SnapLine>> lines = new HashMap<>();
        rows.stream().filter(line -> line.offensePct() > 0).forEach(line -> lines
                .computeIfAbsent(new TeamWeek(line.team(), line.week()), _ -> new ArrayList<>())
                .add(line));
        Map<String, List<TeamGame>> games = new HashMap<>();
        lines.forEach((teamWeek, players) -> {
            SnapCounts.SnapLine busiest = players.stream()
                    .max(Comparator.comparingInt(SnapCounts.SnapLine::offenseSnaps)).orElseThrow();
            int teamSnaps = (int) Math.round(busiest.offenseSnaps() / busiest.offensePct());
            Map<String, Double> shares = new HashMap<>();
            players.forEach(line -> shares.merge(line.position(),
                    (double) line.offenseSnaps() / teamSnaps, Double::sum));
            double places = shares.values().stream().mapToDouble(Double::doubleValue).sum()
                    - shares.getOrDefault("QB", 0.0);
            if (places >= FEWEST_PLACES_FILLED) {
                games.computeIfAbsent(teamWeek.team(), _ -> new ArrayList<>())
                        .add(new TeamGame(teamWeek.week(), teamSnaps, Mix.of(shares)));
            }
        });
        games.values().forEach(played -> played.sort(Comparator.comparingInt(TeamGame::week)));
        return games;
    }

    /**
     * Estimates one player's place in his team's groupings.
     *
     * @param team his team, in Sleeper's codes
     * @param played his games this season; one for another team is left out
     */
    public Estimate over(String team, Position position, List<PlayerUsage.Game> played) {
        if (priorSeasonFinal) {
            return new Estimate.Hidden("no game of this season is final yet, and Otto doesn't "
                    + "estimate a team's groupings from last season");
        }
        Counted counted = counted(team);
        if (counted.games().size() < FEWEST_GAMES) {
            return new Estimate.Hidden(counted.restart()
                    .filter(Restart.NewCoach.class::isInstance).map(Restart.NewCoach.class::cast)
                    .map(coach -> "%s's first game as head coach was week %d, and it takes %d "
                            .formatted(coach.name(), coach.week(), FEWEST_GAMES)
                            + "games to estimate the groupings he uses")
                    .orElse("it takes %d games with complete snap counts to estimate a team's "
                            .formatted(FEWEST_GAMES) + "groupings"));
        }
        List<Integer> weeks = counted.games().stream().map(TeamGame::week).toList();
        List<PlayerUsage.Game> his = played.stream()
                .filter(game -> game.team().equals(team) && game.snaps() != null
                        && game.snaps().offenseSnaps() > 0 && weeks.contains(game.week()))
                .toList();
        double teamSnaps = counted.games().stream()
                .filter(game -> his.stream().anyMatch(one -> one.week() == game.week()))
                .mapToInt(TeamGame::snaps).sum();
        double snapShare = his.stream().mapToInt(game -> game.snaps().offenseSnaps()).sum()
                / Math.max(1, teamSnaps);
        return new Estimate.Shown(weeks, Mix.average(counted.games()), leagueTwoTightEnds,
                counted.restart(),
                his.size() < FEWEST_GAMES ? Role.UNCLEAR : Role.of(position, snapShare),
                snapShare);
    }

    private Counted counted(String team) {
        List<TeamGame> all = games.getOrDefault(team, List.of());
        Optional<Restart.NewCoach> coach = newCoach(team);
        List<TeamGame> underCoach = coach.map(change -> all.stream()
                .filter(game -> game.week() >= change.week()).toList()).orElse(all);
        int split = gamesBeforeShift(underCoach);
        if (split == 0) {
            return new Counted(underCoach, coach.map(Restart.class::cast));
        }
        List<TeamGame> before = underCoach.subList(0, split);
        return new Counted(underCoach.subList(split, underCoach.size()),
                Optional.of(new Restart.Shift(Mix.average(before),
                        before.stream().map(TeamGame::week).toList())));
    }

    private Optional<Restart.NewCoach> newCoach(String team) {
        Restart.NewCoach latest = null;
        String coach = null;
        for (Schedule.Game game : schedule.map(held -> held.playedBy(season, team))
                .orElse(List.of())) {
            Optional<String> named = game.coach(team);
            if (named.isEmpty() || named.get().equals(coach)) {
                continue;
            }
            latest = coach == null ? null : new Restart.NewCoach(named.get(), game.week());
            coach = named.get();
        }
        return Optional.ofNullable(latest);
    }

    private static int gamesBeforeShift(List<TeamGame> games) {
        int clearest = 0;
        double clearestRatio = 0;
        for (int split = FEWEST_GAMES; split <= games.size() - FEWEST_GAMES; split++) {
            for (ToDoubleFunction<Mix> rate : List.<ToDoubleFunction<Mix>>of(Mix::eleven,
                    Mix::twoTightEnds)) {
                double ratio = noiseRatio(rates(games.subList(0, split), rate),
                        rates(games.subList(split, games.size()), rate));
                if (ratio >= SHARP_NOISE_RATIO && ratio > clearestRatio) {
                    clearest = split;
                    clearestRatio = ratio;
                }
            }
        }
        return clearest;
    }

    private static double[] rates(List<TeamGame> games, ToDoubleFunction<Mix> rate) {
        return games.stream().map(TeamGame::mix).mapToDouble(rate).toArray();
    }

    private static double noiseRatio(double[] before, double[] after) {
        double move = Math.abs(mean(before) - mean(after));
        if (move < SHARP_MOVE) {
            return 0;
        }
        double noise = Math.sqrt((squaredSpread(before) + squaredSpread(after))
                / (before.length + after.length - 2)
                * (1.0 / before.length + 1.0 / after.length));
        return noise == 0 ? Double.MAX_VALUE : move / noise;
    }

    private static double mean(double[] values) {
        double sum = 0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.length;
    }

    private static double squaredSpread(double[] values) {
        double mean = mean(values);
        double sum = 0;
        for (double value : values) {
            sum += (value - mean) * (value - mean);
        }
        return sum;
    }
}
