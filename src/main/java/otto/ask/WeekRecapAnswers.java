package otto.ask;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import otto.recap.WeekMatchup.Length;
import otto.recap.WeekMatchup.Side;
import otto.recap.WeekMatchup.Started;
import otto.recap.WeekRecaps;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SleeperAdapter.StarterLine;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;

/** Answers how the user's week was won or lost, and "why?" after it. Code writes both. */
@Component
class WeekRecapAnswers {

    private static final ZoneId EASTERN = ZoneId.of("America/New_York");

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

    private record PlayerInWeek(String gsisId, int week) {
    }

    /**
     * What every week of one season is read with.
     *
     * @param teams the NFL team each player was on in each week
     * @param lastWeek what the user means by "last week"; 0 before week 1 is over
     */
    private record Season(LeagueWeek league, Schedule schedule, PlayByPlay plays,
            Map<PlayerInWeek, String> teams, PlayerIdMap ids, PlayerDirectory directory,
            int lastWeek) {

        LeagueScoring scoring() {
            return new LeagueScoring(league.league().scoringSettings());
        }

        boolean mostlyPlayed(int week) {
            List<Schedule.Game> games = schedule.week(week);
            long over = games.stream().filter(Schedule.Game::finished).count();
            return over > 0 && 2 * over >= games.size();
        }
    }

    /**
     * Explains one week of the user's league.
     *
     * <p>Side effects: reads the league's matchups for the week from Sleeper, and the
     * stored schedule, play-by-play and player files.
     *
     * @param asked the week by its number; empty for last week, which is the week before
     *        until Monday in New York and the one just played from then on
     * @param why true for the plays behind the answer instead of the answer
     * @return the answer, or why there is none in words fit to show the user
     */
    ToolAnswer<Answer> answer(OptionalInt asked, boolean why, Instant now) {
        return ToolAnswer.from(loader.leagueWeek(), league -> inSeason(league, now, season -> {
            int week = asked.orElse(season.lastWeek());
            if (week < 1 || week > season.lastWeek() && !season.mostlyPlayed(week)) {
                return ToolAnswer.unavailable(asked.isEmpty() ? "no week is over yet"
                        : "most of week %d hasn't been played yet".formatted(week));
            }
            return ToolAnswer.from(matchup(season, week, Math.max(week, season.lastWeek())),
                    weeks -> weeks.isEmpty() ? ToolAnswer.unavailable(
                            "you didn't have an opponent in week %d".formatted(week))
                            : answer(week, WeekRecaps.explain(weeks, season.plays(),
                                    season.scoring(), now), why));
        }));
    }

    private ToolAnswer<Answer> inSeason(LeagueWeek league, Instant now,
            Function<Season, ToolAnswer<Answer>> answer) {
        Optional<Schedule> schedule = store.schedule();
        Optional<PlayByPlay> plays = store.playByPlay().filter(held -> !held.priorSeasonFinal());
        Optional<PlayerIdMap> ids = store.playerIds();
        Optional<PlayerDirectory> players = directory.read();
        if (schedule.isEmpty() || plays.isEmpty() || ids.isEmpty() || players.isEmpty()) {
            return ToolAnswer.unavailable("I don't have any plays from this season yet");
        }
        String season = plays.get().season();
        return answer.apply(new Season(league, schedule.get(), plays.get(), teams(season),
                ids.get(), players.get(), lastWeek(schedule.get(), season, now)));
    }

    private Map<PlayerInWeek, String> teams(String season) {
        Map<PlayerInWeek, String> rostered = new HashMap<>();
        store.weeklyRosters().filter(held -> held.season().equals(season)).ifPresent(held ->
                held.rows().forEach(row -> rostered.put(
                        new PlayerInWeek(row.gsisId(), row.week()), row.team())));
        Map<PlayerInWeek, String> playedFor = new HashMap<>();
        store.weeklyStats().filter(held -> held.season().equals(season)).ifPresent(held ->
                held.rows().forEach(row -> playedFor.put(
                        new PlayerInWeek(row.gsisId(), row.week()), row.team())));
        Map<PlayerInWeek, String> teams = new HashMap<>(rostered);
        teams.putAll(playedFor);
        return teams;
    }

    private static int lastWeek(Schedule schedule, String season, Instant now) {
        LocalDate today = now.atZone(EASTERN).toLocalDate();
        return schedule.rows().stream().filter(game -> game.season().equals(season)
                        && !today.isBefore(game.kickoff().atZone(EASTERN).toLocalDate()
                                .with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))))
                .mapToInt(Schedule.Game::week).max().orElse(0);
    }

    private static ToolAnswer<Answer> answer(int week, Explanation explained, boolean why) {
        return ToolAnswer.of(new Answer(week, why ? explained.why() : explained.message()));
    }

    /**
     * Names the user's unluckiest loss of the season so far.
     *
     * <p>Side effects: as {@link #answer}, for every week played.
     *
     * @param why true for the plays behind that week instead of the answer
     * @return the answer, or why there is none in words fit to show the user
     */
    ToolAnswer<Answer> worstBeat(boolean why, Instant now) {
        return ToolAnswer.from(loader.leagueWeek(), league -> inSeason(league, now, season -> {
            List<List<WeekMatchup>> matchups = new ArrayList<>();
            for (int week = 1; week <= season.lastWeek(); week++) {
                if (league.matchupWeeks(week).getFirst() != week) {
                    continue;
                }
                switch (matchup(season, week, season.lastWeek())) {
                    case SourceResult.Ok<List<WeekMatchup>> ok -> matchups.add(ok.value());
                    case SourceResult.Unavailable<List<WeekMatchup>> unavailable -> {
                        return ToolAnswer.unavailable(unavailable);
                    }
                }
            }
            matchups.removeIf(List::isEmpty);
            return WeekRecaps.worstBeat(matchups, season.plays(), season.scoring())
                    .map(explained -> answer(season.lastWeek(), explained, why))
                    .orElseGet(() -> ToolAnswer.unavailable("no week is over yet"));
        }));
    }

    /**
     * Reads the user's matchup that a week belongs to, oldest week first; no weeks when
     * they had no opponent.
     *
     * @param through the newest week to read
     */
    private SourceResult<List<WeekMatchup>> matchup(Season season, int week, int through) {
        List<Integer> weeks = season.league().matchupWeeks(week);
        Length length = weeks.getLast() > through ? Length.FIRST_OF_TWO : Length.ONE_WEEK;
        List<WeekMatchup> read = new ArrayList<>();
        for (int each : weeks.stream().filter(number -> number <= through).toList()) {
            switch (sleeper.matchups(each)) {
                case SourceResult.Ok<List<StarterLine>> ok ->
                    matchup(season, each, length, ok.value()).ifPresent(read::add);
                case SourceResult.Unavailable<List<StarterLine>> unavailable -> {
                    return new SourceResult.Unavailable<>(unavailable.source(),
                            unavailable.reason());
                }
            }
        }
        return new SourceResult.Ok<>(read);
    }

    private static Optional<WeekMatchup> matchup(Season season, int week, Length length,
            List<StarterLine> lines) {
        Optional<StarterLine> user = season.league().userRoster().flatMap(roster ->
                lines.stream().filter(line -> line.rosterId() == roster.rosterId()).findFirst());
        return user.map(StarterLine::matchupId)
                .flatMap(matchup -> lines.stream().filter(line -> matchup.equals(line.matchupId())
                        && line.rosterId() != user.get().rosterId()).findFirst())
                .map(opponent -> matchup(season, week, length, user.get(), opponent, lines));
    }

    private static WeekMatchup matchup(Season season, int week, Length length, StarterLine user,
            StarterLine opponent, List<StarterLine> lines) {
        List<Schedule.Game> games = season.schedule().week(week);
        Side yours = side(season, week, user);
        Side theirs = side(season, week, opponent);
        List<FantasyStarter> starters = Stream.of(yours, theirs)
                .flatMap(side -> side.lineup().stream()).map(Started::starter).toList();
        Set<String> held = season.plays().dropbacks().stream()
                .filter(play -> play.week() == week).map(PlayByPlay.Dropback::gameId)
                .collect(Collectors.toSet());
        List<Instant> missing = games.stream().filter(game -> !held.contains(game.gameId())
                        && starters.stream().anyMatch(starter -> playsIn(game, starter)
                                && (starter.playsOffense() || !game.finished())))
                .map(Schedule.Game::kickoff).toList();
        Map<Integer, Double> others = new HashMap<>();
        if (games.stream().allMatch(Schedule.Game::finished)) {
            lines.stream().filter(line -> line.rosterId() != user.rosterId()
                            && line.rosterId() != opponent.rosterId() && line.total() != 0)
                    .forEach(line -> others.put(line.rosterId(), line.total()));
        }
        return new WeekMatchup(week, length, week == season.lastWeek(), yours, theirs, others,
                missing);
    }

    private static boolean playsIn(Schedule.Game game, FantasyStarter starter) {
        return game.home().equals(starter.team()) || game.away().equals(starter.team());
    }

    private static Side side(Season season, int week, StarterLine line) {
        List<Started> lineup = new ArrayList<>();
        for (int slot = 0; slot < line.starters().size(); slot++) {
            String playerId = line.starters().get(slot);
            if (!StarterLine.EMPTY_SLOT.equals(playerId)) {
                lineup.add(new Started(starter(season, week, playerId), line.points().get(slot)));
            }
        }
        return new Side(season.league().rosters().stream()
                .filter(roster -> roster.rosterId() == line.rosterId())
                .map(RosterSnapshot::manager).findFirst().orElse("the other team"),
                line.total(), lineup);
    }

    private static FantasyStarter starter(Season season, int week, String playerId) {
        PlayerDirectory directory = season.directory();
        Optional<DirectoryPlayer> player = Stream.of(directory.players(), directory.defenders(),
                        directory.specialists())
                .flatMap(held -> Stream.ofNullable(held.get(playerId))).findFirst();
        if (player.isPresent()) {
            String gsisId = season.ids().gsisFor(playerId).orElse(null);
            return new FantasyStarter(gsisId, player.get().fullName(), player.get().position(),
                    season.teams().getOrDefault(new PlayerInWeek(gsisId, week),
                            player.get().team()));
        }
        return PlayerPositions.defenseTeam(playerId)
                .map(team -> new FantasyStarter(null, "The %s defense".formatted(
                        TeamNames.nickname(team)), PlayerPositions.DEFENSE, team))
                .orElseGet(() -> new FantasyStarter(null, "A player I can't name", null, null));
    }
}
