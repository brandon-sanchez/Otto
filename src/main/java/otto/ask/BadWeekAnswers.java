package otto.ask;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.advice.ToolAnswer;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerLookup;
import otto.league.LeagueShape;
import otto.league.LeagueWeek;
import otto.lineup.LeagueScoring;
import otto.lineup.PositionCutoffs;
import otto.matchup.MatchupSources;
import otto.matchup.MatchupSourcesFactory;
import otto.matchup.Position;
import otto.nflverse.PlayerUsage;
import otto.nflverse.Schedule;
import otto.nflverse.WeeklyStats;
import otto.recap.BadWeeks;
import otto.recap.PlayerWeek;
import otto.recap.PlayerWeek.Place;
import otto.snapshot.RosterSnapshot;

/** Answers why a player had a bad week, and "why?" after it. Code writes both. */
@Component
class BadWeekAnswers {

    private static final Duration STILL_BEING_CHARTED = Duration.ofDays(4);

    private final PlayerLookup lookup;
    private final UserWeekLoader loader;
    private final MatchupSourcesFactory sources;
    private final LeaguePoints leaguePoints;
    private final PositionCutoffs startersWithoutSlots;

    BadWeekAnswers(PlayerLookup lookup, UserWeekLoader loader, MatchupSourcesFactory sources,
            LeaguePoints leaguePoints, OttoProperties properties) {
        this.lookup = lookup;
        this.loader = loader;
        this.sources = sources;
        this.leaguePoints = leaguePoints;
        this.startersWithoutSlots = properties.replacementCutoffs();
    }

    /** @param message the whole answer as Telegram HTML */
    record Answer(String player, String message) {
    }

    /**
     * Explains one player's played week.
     *
     * <p>Side effects: reads the stored nflverse documents, and Sleeper's stats and the
     * league's matchups for his weeks (see {@link LeaguePoints}).
     *
     * @param reference the player, by name or Sleeper id
     * @param span the week he was bad in; the season so far means last week
     * @param why true for the numbers behind the answer instead of the answer
     * @return the answer, or why there is none in words fit to show the user
     */
    ToolAnswer<Answer> answer(String reference, StatsSpan span, boolean why, Instant now) {
        StatsSpan week = span instanceof StatsSpan.Season ? new StatsSpan.WeeksAgo(1) : span;
        return switch (lookup.find(reference)) {
            case PlayerLookup.Match.NotFound notFound -> ToolAnswer.unavailable(notFound.reason());
            case PlayerLookup.Match.Found(DirectoryPlayer player) -> Position.of(player.position())
                    .map(position -> ToolAnswer.from(loader.leagueWeek(),
                            league -> explain(player, position, league, week, why, now)))
                    .orElseGet(() -> ToolAnswer.unavailable("I can only do this for quarterbacks, "
                            + "running backs, receivers and tight ends"));
        };
    }

    private ToolAnswer<Answer> explain(DirectoryPlayer player, Position position,
            LeagueWeek league, StatsSpan span, boolean why, Instant now) {
        MatchupSources opened = sources.open();
        Optional<PlayerUsage> usage = opened.usage().filter(held -> !held.priorSeasonFinal());
        Optional<Schedule> schedule = opened.store().schedule();
        Optional<String> gsisId = opened.store().playerIds()
                .flatMap(ids -> ids.gsisFor(player.playerId()));
        if (usage.isEmpty() || schedule.isEmpty() || gsisId.isEmpty()) {
            return ToolAnswer.unavailable("I have no stats for %s this season"
                    .formatted(player.fullName()));
        }
        List<PlayerUsage.Game> games = usage.get().games(gsisId.get());
        String latest = games.isEmpty() ? player.team() : games.getLast().team();
        if (latest == null) {
            return ToolAnswer.unavailable("%s hasn't played this season"
                    .formatted(player.fullName()));
        }
        Function<String, ToolAnswer<StatsSpan.Window>> asking = of -> span.window(schedule.get(),
                usage.get().season(), false, of);
        String team = teamThen(games, asking).orElse(latest);
        ToolAnswer<StatsSpan.Window> window = asking.apply(team);
        if (window.facts() == null) {
            return ToolAnswer.unavailable(window.unavailable());
        }
        int week = window.facts().weeks().getLast();
        Map<String, Double> stats = opened.store().weeklyStats().orElseThrow().rows().stream()
                .filter(line -> line.gsisId().equals(gsisId.get()) && line.week() == week)
                .findFirst().map(WeeklyStats.StatLine::stats).orElse(null);
        if (stats == null) {
            boolean published = usage.get().team(team, week).stream()
                    .anyMatch(game -> game.volume() != null);
            return ToolAnswer.unavailable(published
                    ? "%s didn't play in week %d".formatted(player.fullName(), week)
                    : "the stats from %s's game in week %d aren't in yet".formatted(
                            player.fullName(), week));
        }
        boolean justPlayed = schedule.get().playedBy(usage.get().season(), team).stream()
                .anyMatch(game -> game.week() == week
                        && now.isBefore(game.kickoff().plus(STILL_BEING_CHARTED)));
        boolean everyoneScored = week <= schedule.get()
                .latestCompletedWeek(usage.get().season()).orElse(0);
        PlayerWeek asked = scored(player, position, gsisId.get(), team, week, justPlayed,
                everyoneScored, league, usage.get().season(), games);
        return BadWeeks.explain(asked, usage.get(), stats)
                .map(explained -> ToolAnswer.of(new Answer(player.fullName(),
                        why ? explained.why() : explained.message())))
                .orElseGet(() -> ToolAnswer.unavailable("I have no stats for %s in week %d"
                        .formatted(player.fullName(), week)));
    }

    /** Returns the team he played for in the week asked about, which a trade may have changed. */
    private static Optional<String> teamThen(List<PlayerUsage.Game> games,
            Function<String, ToolAnswer<StatsSpan.Window>> asking) {
        return games.stream().filter(game -> {
            StatsSpan.Window window = asking.apply(game.team()).facts();
            return window != null && window.weeks().getLast() == game.week();
        }).map(PlayerUsage.Game::team).findFirst();
    }

    private PlayerWeek scored(DirectoryPlayer player, Position position, String gsisId,
            String team, int week, boolean justPlayed, boolean everyoneScored, LeagueWeek league,
            String season, List<PlayerUsage.Game> games) {
        LeagueScoring scoring = new LeagueScoring(league.league().scoringSettings());
        List<LeaguePoints.Scored> scored = scoring.isEmpty() ? List.of()
                : leaguePoints.read(new LeaguePoints.Request(scoring, season, true, player, team,
                        games.stream().map(PlayerUsage.Game::week).toList())).scored();
        Optional<LeaguePoints.Rank> soFar = scoring.isEmpty() ? Optional.empty()
                : leaguePoints.read(new LeaguePoints.Request(scoring, season, true, player, team,
                        List.of(week))).rank();
        Optional<LeaguePoints.Rank> rank = soFar.filter(held -> everyoneScored);
        OptionalInt starters = LeagueShape.of(league.league(), league.rosters().size(),
                startersWithoutSlots).replacementRank(position.name());
        return new PlayerWeek(gsisId, player.fullName(), position, player.health(),
                place(league, player.playerId()), week, justPlayed,
                scored.stream().filter(game -> game.week() == week)
                        .mapToDouble(LeaguePoints.Scored::points).findFirst(),
                rank.map(held -> OptionalInt.of(held.rank())).orElse(OptionalInt.empty()),
                soFar.isPresent() && starters.isPresent()
                        && soFar.get().rank() <= starters.getAsInt(),
                scored.stream().filter(game -> game.week() != week)
                        .mapToDouble(LeaguePoints.Scored::points).average(),
                rank.map(LeaguePoints.Rank::teams).orElse(OptionalInt.empty()));
    }

    private static Place place(LeagueWeek league, String playerId) {
        Optional<RosterSnapshot> user = league.userRoster();
        if (user.isEmpty() || !user.get().players().contains(playerId)) {
            return Place.NOT_ON_TEAM;
        }
        return user.get().starters().contains(playerId) ? Place.STARTING : Place.ON_BENCH;
    }
}
