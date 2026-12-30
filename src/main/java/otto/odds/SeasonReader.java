package otto.odds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.alerts.SelfReportService;
import otto.directory.PlayerHealth;
import otto.league.LeagueWeek;
import otto.lineup.GameWeek;
import otto.lineup.ProjectionTable;
import otto.lineup.Slot;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SleeperAdapter.TeamGame;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;

/**
 * Reads what the simulation needs from Sleeper: every week of the league's
 * schedule with its scores, the last few weeks' projections and the NFL's
 * byes. Everything comes through the cadence-gated adapter, so a second
 * question soon after costs no requests.
 */
@Component
class SeasonReader {

    private static final int WEEKS_TO_LOOK_BACK = 4;

    private static final int GAMES_TO_AVERAGE = 3;

    private static final Set<PlayerHealth> LONG_TERM = Set.of(PlayerHealth.IR, PlayerHealth.PUP);

    private final SleeperAdapter sleeper;
    private final SelfReportService selfReport;

    SeasonReader(SleeperAdapter sleeper, SelfReportService selfReport,
            OttoProperties properties) {
        this.sleeper = sleeper.cachedWithin(properties.sleeperCadence());
        this.selfReport = selfReport;
    }

    sealed interface Reading {

        record Ready(LeagueSeason season) implements Reading {
        }

        /** Sleeper didn't answer for a week, or pairs some team with nobody. */
        record Missing() implements Reading {
        }

        /** The standings don't match the scores, as when a commissioner changes a result. */
        record ChangedResults() implements Reading {
        }
    }

    /**
     * Reads the season.
     *
     * @param slots the league's starting slots
     * @param weeksPlayed the weeks counted in the standings, at least one
     */
    Reading read(LeagueWeek league, List<Slot> slots, int weeksPlayed) {
        String nflSeason = league.week().seasonWeek().orElseThrow().season();
        int lastWeek = league.lastRegularWeek().orElseThrow();
        List<RosterSnapshot> teams = league.rosters();
        Map<Integer, Integer> indexes = new HashMap<>();
        teams.forEach(team -> indexes.put(team.rosterId(), indexes.size()));

        double[][] scores = new double[weeksPlayed][];
        int[][] opponents = new int[lastWeek][];
        for (int week = 1; week <= lastWeek; week++) {
            Optional<List<TeamGame>> games = answer(sleeper.schedule(week));
            Optional<int[]> faced = games.flatMap(all -> opponentsByTeam(all, indexes));
            if (faced.isEmpty()) {
                return new Reading.Missing();
            }
            opponents[week - 1] = faced.get();
            if (week <= weeksPlayed) {
                double[] scored = new double[teams.size()];
                games.get().forEach(game -> scored[indexes.get(game.rosterId())] = game.points());
                scores[week - 1] = scored;
            }
        }

        List<ProjectionTable> recent = new ArrayList<>();
        int firstRecent = Math.max(1, weeksPlayed - WEEKS_TO_LOOK_BACK + 1);
        for (int week = firstRecent; week <= weeksPlayed; week++) {
            Optional<ProjectionTable> table = answer(sleeper.projections(nflSeason, week))
                    .map(lines -> new ProjectionTable(league.week().scoring(), lines))
                    .filter(ProjectionTable::projectsAnyone);
            if (table.isEmpty()) {
                return new Reading.Missing();
            }
            recent.add(table.get());
        }
        List<Set<String>> sittingOut = new ArrayList<>();
        for (int week = weeksPlayed + 1; week <= lastWeek; week++) {
            Optional<GameWeek> games = answer(sleeper.games(nflSeason, week)).map(GameWeek::of);
            if (games.isEmpty()) {
                return new Reading.Missing();
            }
            sittingOut.add(sittingOut(teams, games.get(), week == weeksPlayed + 1));
        }

        Map<String, String> positions = positions(teams, recent);
        LeagueSeason season = new LeagueSeason(teams, scores, opponents,
                form(positions, recent), positions, sittingOut, slots,
                league.league().playoffTeams());
        return matchesTheStandings(season) ? new Reading.Ready(season)
                : new Reading.ChangedResults();
    }

    private static Optional<int[]> opponentsByTeam(List<TeamGame> games,
            Map<Integer, Integer> indexes) {
        Map<Integer, List<Integer>> byPairing = new HashMap<>();
        for (TeamGame game : games) {
            if (game.pairing().isEmpty() || !indexes.containsKey(game.rosterId())) {
                return Optional.empty();
            }
            byPairing.computeIfAbsent(game.pairing().get(), _ -> new ArrayList<>())
                    .add(indexes.get(game.rosterId()));
        }
        if (games.size() != indexes.size()
                || byPairing.values().stream().anyMatch(pair -> pair.size() != 2)) {
            return Optional.empty();
        }
        int[] opponents = new int[games.size()];
        byPairing.values().forEach(pair -> {
            opponents[pair.get(0)] = pair.get(1);
            opponents[pair.get(1)] = pair.get(0);
        });
        return Optional.of(opponents);
    }

    private static Map<String, String> positions(List<RosterSnapshot> teams,
            List<ProjectionTable> recent) {
        Map<String, String> positions = new HashMap<>();
        for (RosterSnapshot team : teams) {
            for (String playerId : team.players()) {
                recent.stream()
                        .flatMap(table -> table.positionOf(playerId,
                                team.playerPositions().get(playerId)).stream())
                        .findFirst()
                        .ifPresent(position -> positions.put(playerId, position));
            }
        }
        return positions;
    }

    private static Map<String, Double> form(Map<String, String> positions,
            List<ProjectionTable> recent) {
        Map<String, Double> form = new HashMap<>();
        positions.forEach((playerId, position) -> {
            List<Double> projected = recent.stream()
                    .flatMap(table -> table.points(playerId, position).stream())
                    .filter(points -> points > 0)
                    .toList();
            projected.stream().skip(Math.max(0, projected.size() - GAMES_TO_AVERAGE))
                    .mapToDouble(Double::doubleValue).average()
                    .ifPresent(average -> form.put(playerId, average));
        });
        return form;
    }

    private static Set<String> sittingOut(List<RosterSnapshot> teams, GameWeek games,
            boolean nextWeek) {
        Set<String> sittingOut = new HashSet<>();
        for (RosterSnapshot team : teams) {
            for (String playerId : team.players()) {
                PlayerHealth health = team.playerHealth().get(playerId);
                boolean hurt = health != null
                        && (nextWeek ? health.rulesOutPlaying() : LONG_TERM.contains(health));
                if (hurt || games.onBye(team.playerTeams().get(playerId))) {
                    sittingOut.add(playerId);
                }
            }
        }
        return sittingOut;
    }

    private static boolean matchesTheStandings(LeagueSeason season) {
        RemainingSeason played = new RemainingSeason(season.scores(), season.opponents(),
                new double[season.sittingOut().size()][season.teams().size()],
                season.playoffTeams());
        return IntStream.range(0, season.teams().size()).allMatch(team -> {
            SleeperAdapter.TeamRecord record = season.teams().get(team).teamRecord();
            return played.wins(team) == record.wins() + record.ties() / 2.0;
        });
    }

    private <T> Optional<T> answer(SourceResult<T> result) {
        selfReport.reportIfUnavailable(result);
        return result instanceof SourceResult.Ok<T> ok ? Optional.of(ok.value())
                : Optional.empty();
    }
}
