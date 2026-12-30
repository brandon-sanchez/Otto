package otto.injuries;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.injuries.Sidelined.Return;
import otto.injuries.Sidelined.Timing;
import otto.league.LeagueWeek;
import otto.nflverse.InjuryReports;
import otto.nflverse.InjuryReports.GameStatus;
import otto.nflverse.NflverseStore;
import otto.nflverse.Schedule;
import otto.nflverse.Transactions;
import otto.nflverse.Transactions.Kind;
import otto.nflverse.WeeklyStats;
import otto.lineup.GameWeek;
import otto.research.ResearchCache;
import otto.research.ReturnTimeline;
import otto.research.ReturnTimeline.Cited;

@Component
class SidelinedPlayers {

    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final long DAYS_PER_WEEK = 7;

    private static final int FEWEST_RESERVE_GAMES = 4;

    private final NflverseStore nflverse;
    private final ResearchCache research;
    private final Clock clock;

    SidelinedPlayers(NflverseStore nflverse, ResearchCache research, Clock clock) {
        this.nflverse = nflverse;
        this.research = research;
        this.clock = clock;
    }

    /**
     * Reads one player who is out or on a reserve list.
     *
     * <p>Side effects: one live read of his news, which the research cache keeps.
     *
     * @param week the regular-season week now
     */
    Sidelined read(DirectoryPlayer player, LeagueWeek league, int week) {
        Optional<String> gsisId = nflverse.playerIds()
                .flatMap(ids -> ids.gsisFor(player.playerId()));
        Optional<String> bodyPart = player.injury().flatMap(InjuryNames::bodyPart)
                .or(() -> gsisId.flatMap(id -> listed(id, week)));
        Return expected = expected(player, gsisId, bodyPart, week);
        OptionalDouble average = gsisId.map(id -> SeasonForm.pointsPerGame(nflverse, id, week))
                .orElse(OptionalDouble.empty());
        return new Sidelined(player.playerId(), player.fullName(),
                bodyPart.map(InjuryNames::withArticle), expected, average,
                timing(expected, week, league.lastPlayoffWeek()));
    }

    private Return expected(DirectoryPlayer player, Optional<String> gsisId,
            Optional<String> bodyPart, int week) {
        Optional<Return> news = reported(player, gsisId, week);
        if (player.health() == PlayerHealth.IR) {
            Return rule = gsisId.flatMap(id -> onReserve(id, player.team(), week))
                    .orElseGet(Return.Reserved::new);
            return news.filter(story -> !overrules(rule, story, week))
                    .map(story -> noSoonerThan(rule, story, week)).orElse(rule);
        }
        return news.or(() -> player.health() == PlayerHealth.OUT
                        ? usual(gsisId, bodyPart, week) : Optional.empty())
                .orElseGet(Return.Unknown::new);
    }

    /** Whether the reserve rule keeps him out longer than a story says, or says more than it. */
    private static boolean overrules(Return rule, Return story, int week) {
        int allowed = switch (rule) {
            case Return.ReservedForTheYear _ -> Integer.MAX_VALUE;
            case Return.ReservedUntil until -> until.week();
            default -> 0;
        };
        return switch (story) {
            case Return.Overdue _ -> true;
            case Return.NoTimetable _ -> allowed > 0;
            case Return.WeeksOut out -> week + out.most() < allowed;
            case Return.DueBack due -> due.week() < allowed;
            default -> false;
        };
    }

    /** Moves the short end of a story's range up to the first week the reserve rule allows. */
    private static Return noSoonerThan(Return rule, Return story, int week) {
        return rule instanceof Return.ReservedUntil(LocalDate since, int allowed)
                && story instanceof Return.WeeksOut(int fewest, int most, Cited source)
                && week + fewest < allowed
                ? new Return.WeeksOnReserve(allowed - week, most, source, since) : story;
    }

    private Optional<Return> reported(DirectoryPlayer player, Optional<String> gsisId,
            int week) {
        Instant now = clock.instant();
        ReturnTimeline timeline = ReturnTimeline.from(
                research.refresh(player.playerId()).research(), now);
        Predicate<Cited> isNews = story -> gsisId
                .flatMap(id -> SeasonForm.lastGame(nflverse, id, week))
                .map(game -> cameAfter(story, game, now, week))
                .orElse(true);
        return switch (timeline) {
            case ReturnTimeline.SeasonEnding(Cited source) when isNews.test(source) ->
                    Optional.<Return>of(new Return.SeasonOver(source));
            case ReturnTimeline.WeeksOut(int fewest, int most, Cited source)
                    when isNews.test(source) -> {
                int weeksAgo = weeksSince(source, now);
                yield Optional.of(most <= weeksAgo ? new Return.Overdue(source)
                                : new Return.WeeksOut(Math.max(1, fewest - weeksAgo),
                                        most - weeksAgo, source));
            }
            case ReturnTimeline.ByWeek(int back, Cited source) when isNews.test(source) ->
                    Optional.of(back <= week ? new Return.Overdue(source)
                                    : new Return.DueBack(back, source));
            case ReturnTimeline.NoTimetable(Cited source) when isNews.test(source) ->
                    Optional.<Return>of(new Return.NoTimetable(source));
            default -> Optional.empty();
        };
    }

    /**
     * Whether a story came out after a game kicked off; one from before it is
     * about an injury he came back from. Counts in weeks when the schedule
     * doesn't have the game.
     */
    private boolean cameAfter(Cited story, WeeklyStats.StatLine game, Instant now, int week) {
        return kickoff(game).map(story.published()::isAfter)
                .orElseGet(() -> week - weeksSince(story, now) >= game.week());
    }

    private static int weeksSince(Cited story, Instant now) {
        return (int) (Duration.between(story.published(), now).toDays() / DAYS_PER_WEEK);
    }

    private Optional<Instant> kickoff(WeeklyStats.StatLine played) {
        String season = nflverse.weeklyStats().map(WeeklyStats::season).orElse("");
        return nflverse.schedule().map(Schedule::rows).stream()
                .flatMap(List::stream)
                .filter(game -> game.season().equals(season) && game.week() == played.week()
                        && (game.home().equals(played.team())
                                || game.away().equals(played.team())))
                .map(Schedule.Game::kickoff)
                .findFirst();
    }

    private Optional<Return> usual(Optional<String> gsisId, Optional<String> bodyPart,
            int week) {
        return bodyPart.flatMap(TypicalAbsence::of).map(absence -> new Return.Typical(absence,
                gsisId.map(id -> gamesMissed(id, week)).orElse(0)));
    }

    /** Empty when the newest placement on record is one he has already come back from. */
    private Optional<Return> onReserve(String gsisId, String team, int week) {
        Optional<LocalDate> since = nflverse.transactions().map(Transactions::rows).stream()
                .flatMap(List::stream)
                .filter(move -> move.kind() == Kind.INJURED_RESERVE
                        && move.gsisId().equals(gsisId))
                .map(Transactions.Move::date)
                .max(Comparator.naturalOrder());
        String season = nflverse.transactions().map(Transactions::season).orElse("");
        List<Schedule.Game> games = nflverse.schedule().map(Schedule::rows).stream()
                .flatMap(List::stream)
                .filter(game -> game.season().equals(season)
                        && (game.home().equals(team) || game.away().equals(team)))
                .toList();
        if (since.isEmpty() || games.isEmpty()) {
            return Optional.empty();
        }
        LocalDate day = since.get();
        List<Integer> weeksSince = games.stream()
                .filter(game -> !game.kickoff().atZone(EASTERN).toLocalDate().isBefore(day))
                .map(Schedule.Game::week)
                .sorted()
                .toList();
        int lastPlayed = SeasonForm.lastPlayed(nflverse, gsisId, week).orElse(0);
        if (!weeksSince.isEmpty() && lastPlayed >= weeksSince.getFirst()) {
            return Optional.empty();
        }
        if (weeksSince.size() <= FEWEST_RESERVE_GAMES) {
            return Optional.of(new Return.ReservedForTheYear(day));
        }
        int allowed = weeksSince.get(FEWEST_RESERVE_GAMES);
        return Optional.of(allowed > week ? new Return.ReservedUntil(day, allowed)
                : new Return.FreeToReturn(day, allowed));
    }

    private int gamesMissed(String gsisId, int week) {
        int lastPlayed = SeasonForm.lastPlayed(nflverse, gsisId, week).orElse(0);
        return (int) nflverse.injuryReports().map(InjuryReports::rows).stream()
                .flatMap(List::stream)
                .filter(row -> row.gsisId().equals(gsisId) && row.status() == GameStatus.OUT
                        && row.week() > lastPlayed && row.week() < week)
                .count();
    }

    private Optional<String> listed(String gsisId, int week) {
        return nflverse.injuryReports().map(InjuryReports::rows).stream()
                .flatMap(List::stream)
                .filter(row -> row.gsisId().equals(gsisId) && row.week() <= week
                        && row.injury() != null)
                .max(Comparator.comparingInt(InjuryReports.Listing::week))
                .flatMap(row -> InjuryNames.bodyPart(row.injury()));
    }

    private static Timing timing(Return expected, int week, OptionalInt lastWeek) {
        int last = lastWeek.orElse(GameWeek.LAST_NFL_WEEK);
        if (week >= last) {
            return Timing.TOO_LATE;
        }
        return switch (expected) {
            case Return.SeasonOver _ -> Timing.TOO_LATE;
            case Return.WeeksOut out -> between(week + out.fewest(), week + out.most(), last);
            case Return.WeeksOnReserve out ->
                    between(week + out.fewest(), week + out.most(), last);
            case Return.DueBack due -> between(due.week(), due.week(), last);
            case Return.ReservedForTheYear _ -> Timing.TOO_LATE;
            case Return.ReservedUntil until -> between(until.week(), until.week(), last);
            case Return.Typical typical -> between(week + 1, week + Math.max(1,
                    typical.absence().games() - typical.missed()), last);
            case Return.FreeToReturn _, Return.Reserved _, Return.NoTimetable _,
                    Return.Overdue _, Return.Unknown _ -> Timing.IN_TIME;
        };
    }

    private static Timing between(int soonest, int latest, int last) {
        return soonest > last ? Timing.TOO_LATE
                : latest > last ? Timing.MAYBE_TOO_LATE : Timing.IN_TIME;
    }
}
