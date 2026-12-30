package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.advice.ToolAnswer;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.league.LeagueWeek;
import otto.lineup.LeagueScoring;
import otto.lineup.PlayerPositions;
import otto.matchup.TeamNames;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayerIdMap;
import otto.nflverse.Schedule;
import otto.recap.Explanation;
import otto.recap.FantasyStarter;
import otto.recap.WeekMatchup;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;
import otto.recap.WeekRecaps;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SleeperAdapter.StarterLine;
import otto.snapshot.RosterSnapshot;

/** Answers how the user's week was won or lost, and "why?" after it. Code writes both. */
@Component
class WeekRecapAnswers {

    private final UserWeekLoader loader;
    private final SleeperAdapter sleeper;
    private final NflverseStore store;
    private final PlayerDirectoryStore directory;

    WeekRecapAnswers(UserWeekLoader loader, SleeperAdapter sleeper, NflverseStore store,
            PlayerDirectoryStore directory, OttoProperties properties) {
        this.loader = loader;
        this.sleeper = sleeper.cachedWithin(properties.sleeperCadence());
        this.store = store;
        this.directory = directory;
    }

    /** @param message the whole answer as Telegram HTML */
    record Answer(int week, String message) {
    }

    /** What every week of one season is read with. */
    private record Season(LeagueWeek league, Schedule schedule, PlayByPlay plays,
            PlayerIdMap ids, PlayerDirectory directory, int lastWeek) {
    }

    /**
     * Explains one week of the user's league.
     *
     * <p>Side effects: reads the league's matchups for the week from Sleeper, and the
     * stored schedule, play-by-play and player files.
     *
     * @param asked the week by its number; empty for the last one played
     * @param why true for the plays behind the answer instead of the answer
     * @return the answer, or why there is none in words fit to show the user
     */
    ToolAnswer<Answer> answer(OptionalInt asked, boolean why, Instant now) {
        return ToolAnswer.from(loader.leagueWeek(), league -> inSeason(league, season -> {
            int week = asked.orElse(season.lastWeek());
            return week < 1 || week > season.lastWeek()
                    ? ToolAnswer.unavailable(asked.isEmpty() ? "no week has been played yet"
                            : "most of week %d hasn't been played yet".formatted(week))
                    : ToolAnswer.from(sleeper.matchups(week),
                            lines -> explain(season, week, lines, why, now));
        }));
    }

    private ToolAnswer<Answer> inSeason(LeagueWeek league,
            Function<Season, ToolAnswer<Answer>> answer) {
        Optional<Schedule> schedule = store.schedule();
        Optional<PlayByPlay> plays = store.playByPlay().filter(held -> !held.priorSeasonFinal());
        Optional<PlayerIdMap> ids = store.playerIds();
        Optional<PlayerDirectory> players = directory.read();
        if (schedule.isEmpty() || plays.isEmpty() || ids.isEmpty() || players.isEmpty()) {
            return ToolAnswer.unavailable("I don't have any plays from this season yet");
        }
        return answer.apply(new Season(league, schedule.get(), plays.get(), ids.get(),
                players.get(), lastWeek(schedule.get(), plays.get().season())));
    }

    /** Returns the newest week at least half of whose games are over, or 0 before week 1 is. */
    private static int lastWeek(Schedule schedule, String season) {
        int completed = schedule.latestCompletedWeek(season).orElse(0);
        List<Schedule.Game> next = schedule.week(completed + 1);
        long over = next.stream().filter(Schedule.Game::finished).count();
        return over > 0 && 2 * over >= next.size() ? completed + 1 : completed;
    }

    private ToolAnswer<Answer> explain(Season season, int week, List<StarterLine> lines,
            boolean why, Instant now) {
        Optional<StarterLine> user = season.league().userRoster()
                .flatMap(roster -> line(lines, roster.rosterId()));
        if (user.isEmpty()) {
            return ToolAnswer.unavailable("I can't find a team of yours in this league that week");
        }
        Optional<StarterLine> opponent = user.map(StarterLine::matchupId).flatMap(matchup ->
                lines.stream().filter(line -> matchup.equals(line.matchupId())
                        && line.rosterId() != user.get().rosterId()).findFirst());
        if (opponent.isEmpty()) {
            return ToolAnswer.unavailable("you didn't have an opponent in week %d".formatted(week));
        }
        WeekMatchup matchup = matchup(season, week, user.get(), opponent.get(), lines);
        Explanation explained = WeekRecaps.explain(matchup, season.plays(),
                new LeagueScoring(season.league().league().scoringSettings()), now);
        return ToolAnswer.of(new Answer(week, why ? explained.why() : explained.message()));
    }

    private static WeekMatchup matchup(Season season, int week, StarterLine user,
            StarterLine opponent, List<StarterLine> lines) {
        List<Schedule.Game> games = season.schedule().week(week);
        Side yours = side(season, user);
        Side theirs = side(season, opponent);
        Set<String> teams = Stream.of(yours, theirs).flatMap(side -> side.lineup().stream())
                .map(started -> started.starter().team()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<String> held = season.plays().dropbacks().stream()
                .filter(play -> play.week() == week).map(PlayByPlay.Dropback::gameId)
                .collect(Collectors.toSet());
        List<Instant> missing = games.stream()
                .filter(game -> !held.contains(game.gameId())
                        && (teams.contains(game.home()) || teams.contains(game.away())))
                .map(Schedule.Game::kickoff).toList();
        return new WeekMatchup(week, week == season.lastWeek() ? "last week" : "that week", yours,
                theirs, games.stream().allMatch(Schedule.Game::finished) ? lines.stream()
                        .filter(line -> line.rosterId() != user.rosterId()
                                && line.rosterId() != opponent.rosterId()
                                && line.total() != 0)
                        .map(StarterLine::total).toList() : List.of(), missing);
    }

    private static Side side(Season season, StarterLine line) {
        List<Started> lineup = new ArrayList<>();
        for (int slot = 0; slot < line.starters().size(); slot++) {
            String playerId = line.starters().get(slot);
            if (!StarterLine.EMPTY_SLOT.equals(playerId)) {
                lineup.add(new Started(starter(season, playerId), line.points().get(slot)));
            }
        }
        return new Side(season.league().rosters().stream()
                .filter(roster -> roster.rosterId() == line.rosterId())
                .map(RosterSnapshot::manager).findFirst().orElse("the other team"),
                line.total(), lineup);
    }

    /** Names a starter; the directory keeps no team defenses or kickers. */
    private static FantasyStarter starter(Season season, String playerId) {
        DirectoryPlayer player = season.directory().players().getOrDefault(playerId,
                season.directory().defenders().get(playerId));
        if (player != null) {
            return new FantasyStarter(season.ids().gsisFor(playerId).orElse(null),
                    player.fullName(), player.position(), player.team());
        }
        return PlayerPositions.defenseTeam(playerId)
                .map(team -> new FantasyStarter(null, "The %s defense".formatted(
                        TeamNames.nickname(team)), PlayerPositions.DEFENSE, team))
                .orElseGet(() -> new FantasyStarter(null, "The kicker", PlayerPositions.KICKER,
                        null));
    }

    private static Optional<StarterLine> line(List<StarterLine> lines, int rosterId) {
        return lines.stream().filter(line -> line.rosterId() == rosterId).findFirst();
    }
}
