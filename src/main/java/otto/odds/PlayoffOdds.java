package otto.odds;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.alerts.SelfReportService;
import otto.check.SeasonWeek;
import otto.league.LeagueWeek;
import otto.league.PlayoffMath;
import otto.league.PlayoffRace;
import otto.league.Seeding;
import otto.lineup.GameWeek;
import otto.lineup.LineupOptimizer;
import otto.lineup.Slot;
import otto.odds.Outlook.BigGame;
import otto.odds.Outlook.Untried;
import otto.sleeper.LeagueRules;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SleeperAdapter.BracketGame;
import otto.sleeper.SourceResult;
import otto.snapshot.LeagueStatus;
import otto.snapshot.RosterSnapshot;

/**
 * Works out a team's chance of making the league's playoffs by playing out
 * the games left, and says plainly when there are no good odds to give.
 */
@Component
public class PlayoffOdds {

    /** The fewest weeks played the odds were tested from. */
    public static final int FIRST_TESTED_WEEK = 3;

    private static final double BIG_SWING = 0.2;

    private static final double CLEARLY_BIGGER = 0.04;

    private static final List<Slot> OVERLAPPING_FLEXES = List.of(
            new Slot("REC_FLEX", Set.of("WR", "TE")), new Slot("WRRB_FLEX", Set.of("WR", "RB")));

    private final SeasonReader reader;
    private final SleeperAdapter sleeper;
    private final SelfReportService selfReport;
    private final LineupOptimizer optimizer;

    PlayoffOdds(SeasonReader reader, SleeperAdapter sleeper, SelfReportService selfReport,
            LineupOptimizer optimizer, OttoProperties properties) {
        this.reader = reader;
        this.sleeper = sleeper.cachedWithin(properties.sleeperCadence());
        this.selfReport = selfReport;
        this.optimizer = optimizer;
    }

    /**
     * Returns the team's outlook. The same league in the same week gives
     * the same odds each time it is asked.
     *
     * <p>Side effects: Sleeper reads of the league's whole schedule, up to
     * four weeks of projections and each remaining week's NFL games, or of
     * the playoff bracket once the regular season is over. All are answered
     * from the cache while it is within the cadence interval.
     */
    public Outlook outlook(LeagueWeek league, RosterSnapshot team, Instant now) {
        if (yetToStart(league, now)) {
            return new Outlook.NotStarted(firstWeek(league));
        }
        return withoutOdds(league, team).orElseGet(() -> odds(league, team, now));
    }

    /**
     * Returns what a trade does to the team's chance, or empty when the
     * change is too small to mean anything or the league gets no odds.
     *
     * <p>Side effects: the same reads as {@link #outlook}.
     *
     * @param gets the ids of the players the team receives
     * @param gives the ids of the players it sends the partner
     */
    public Optional<TradeEffect> tradeEffect(LeagueWeek league, RosterSnapshot team,
            RosterSnapshot partner, Set<String> gets, Set<String> gives) {
        if (withoutOdds(league, team).isPresent()) {
            return Optional.empty();
        }
        int played = weeksPlayed(league, team);
        if (!(reader.read(league, testedSlots(league).orElseThrow(), played)
                instanceof SeasonReader.Reading.Ready(LeagueSeason season))) {
            return Optional.empty();
        }
        Map<Integer, Set<String>> traded = Map.of(
                team.rosterId(), afterTrading(team, gets, gives),
                partner.rosterId(), afterTrading(partner, gives, gets));
        TradeEffect effect = new TradeEffect(
                chance(season.asItStands(optimizer), season.indexOf(team), seed(league, played)),
                chance(season.withRosters(optimizer, traded), season.indexOf(team),
                        seed(league, played)));
        return Optional.of(effect).filter(TradeEffect::worthSaying);
    }

    private static Chance chance(RemainingSeason season, int team, long seed) {
        return new Chance(SeasonSimulation.play(season, team, seed, SeasonSimulation.RUNS)
                .chance(team));
    }

    private static Set<String> afterTrading(RosterSnapshot team, Set<String> gets,
            Set<String> gives) {
        Set<String> players = new HashSet<>(team.players());
        players.removeAll(gives);
        players.addAll(gets);
        return players;
    }

    private Optional<Outlook> withoutOdds(LeagueWeek league, RosterSnapshot team) {
        if (!drafted(league)) {
            return Optional.of(new Outlook.NotDrafted(untried(league)));
        }
        int playoffTeams = league.league().playoffTeams();
        if (playoffTeams <= 0 || league.lastRegularWeek().isEmpty()
                || league.week().seasonWeek().isEmpty()) {
            return Optional.of(new Outlook.MissingData(Optional.empty()));
        }
        int played = weeksPlayed(league, team);
        int lastWeek = league.lastRegularWeek().getAsInt();
        Standing standing = standing(league, team);
        SeasonWeek now = league.week().seasonWeek().get();
        if (played >= lastWeek || afterWeek(now, lastWeek) && playoffsUnderway()) {
            return Optional.of(new Outlook.SeasonOver(standing, playoffRun(league, team),
                    !league.league().rules().season().divisions()));
        }
        if (PlayoffRace.of(league).isEmpty()) {
            return Optional.of(new Outlook.EveryoneMakesIt(league.rosters().size()));
        }
        boolean behind = !now.beforeTheSeason() && played < now.number() - 1
                || !oddTeams(league) && league.rosters().stream().anyMatch(other ->
                        other.teamRecord().games() != team.teamRecord().games());
        if (afterWeek(now, lastWeek) || behind) {
            return Optional.of(new Outlook.AwaitingScores(played + 1));
        }
        Optional<Untried> untried = untried(league);
        if (untried.isPresent()) {
            return Optional.of(new Outlook.Untested(untried.get(), standing));
        }
        if (played < FIRST_TESTED_WEEK) {
            return Optional.of(new Outlook.TooEarly(standing, played));
        }
        return switch (PlayoffMath.fate(league.rosters(), team, playoffTeams, lastWeek)) {
            case IN -> Optional.of(new Outlook.Clinched(standing));
            case OUT -> Optional.of(new Outlook.Eliminated(standing));
            case OPEN -> Optional.empty();
        };
    }

    private Outlook odds(LeagueWeek league, RosterSnapshot team, Instant now) {
        int played = weeksPlayed(league, team);
        Standing standing = standing(league, team);
        return switch (reader.read(league, testedSlots(league).orElseThrow(), played)) {
            case SeasonReader.Reading.Missing _ -> new Outlook.MissingData(Optional.of(standing));
            case SeasonReader.Reading.ChangedResults _ ->
                    new Outlook.Untested(Untried.CHANGED_RESULTS, standing);
            case SeasonReader.Reading.Ready(LeagueSeason season) -> {
                int index = season.indexOf(team);
                SeasonSimulation.Outcome outcome = SeasonSimulation.play(
                        season.asItStands(optimizer), index, seed(league, played),
                        SeasonSimulation.RUNS);
                yield new Outlook.Odds(new Chance(outcome.chance(index)),
                        outcome.madeIt()[index], outcome.runs(),
                        bigGame(league, season, index, outcome, played), standing,
                        underway(league, played, now));
            }
        };
    }

    private static Optional<BigGame> bigGame(LeagueWeek league, LeagueSeason season, int team,
            SeasonSimulation.Outcome outcome, int played) {
        double[] swings = IntStream.range(0, outcome.won().length)
                .mapToDouble(week -> outcome.chanceIfWon(week) - outcome.chanceIfLost(team, week))
                .toArray();
        int biggest = IntStream.range(0, swings.length)
                .reduce((one, other) -> swings[other] > swings[one] ? other : one).orElseThrow();
        boolean standsOut = swings[biggest] >= BIG_SWING
                && IntStream.range(0, swings.length).filter(week -> week != biggest)
                        .allMatch(week -> swings[biggest] - swings[week] >= CLEARLY_BIGGER);
        if (!standsOut) {
            return Optional.empty();
        }
        int week = played + 1 + biggest;
        return Optional.of(new BigGame(week,
                week - league.week().seasonWeek().orElseThrow().number(),
                season.teams().get(season.opponents()[week - 1][team]).manager(),
                new Chance(outcome.chanceIfWon(biggest)),
                new Chance(outcome.chanceIfLost(team, biggest))));
    }

    private boolean playoffsUnderway() {
        return bracket().stream().anyMatch(game -> game.winner().isPresent());
    }

    private PlayoffRun playoffRun(LeagueWeek league, RosterSnapshot team) {
        return PlayoffRun.of(bracket(), league.league().playoffTeams(), team.rosterId(),
                rosterId -> league.rosters().stream()
                        .filter(roster -> roster.rosterId() == rosterId)
                        .map(RosterSnapshot::manager).findFirst());
    }

    private List<BracketGame> bracket() {
        SourceResult<List<BracketGame>> bracket = sleeper.playoffBracket();
        selfReport.reportIfUnavailable(bracket);
        return bracket instanceof SourceResult.Ok<List<BracketGame>> ok ? ok.value() : List.of();
    }

    private static Optional<Untried> untried(LeagueWeek league) {
        LeagueRules.RegularSeason season = league.league().rules().season();
        if (season.divisions()) {
            return Optional.of(Untried.DIVISIONS);
        }
        if (season.bestBall()) {
            return Optional.of(Untried.BEST_BALL);
        }
        if (season.medianGames()) {
            return Optional.of(Untried.MEDIAN_GAMES);
        }
        if (oddTeams(league)) {
            return Optional.of(Untried.ODD_TEAMS);
        }
        if (firstWeek(league) > 1) {
            return Optional.of(Untried.LATE_START);
        }
        return testedSlots(league).isEmpty() ? Optional.of(Untried.UNKNOWN_SLOTS)
                : Optional.empty();
    }

    private static Optional<List<Slot>> testedSlots(LeagueWeek league) {
        List<Slot> slots = league.week().startingSlots().stream()
                .map(slot -> OVERLAPPING_FLEXES.stream()
                        .filter(flex -> flex.name().equals(slot.name())).findFirst().orElse(slot))
                .toList();
        boolean known = !slots.isEmpty() && slots.stream()
                .allMatch(slot -> slot.modelledExactly() || OVERLAPPING_FLEXES.contains(slot));
        return known ? Optional.of(slots) : Optional.empty();
    }

    private static Standing standing(LeagueWeek league, RosterSnapshot team) {
        int weeksLeft = Math.max(0, league.lastRegularWeek().orElseThrow()
                - weeksPlayed(league, team));
        PlayoffRace race = new PlayoffRace(
                league.rosters().stream().sorted(Seeding.BY_SEED).toList(),
                league.league().playoffTeams());
        int seed = race.seed(team);
        boolean spotForEveryone = race.playoffTeams() >= league.rosters().size();
        return new Standing(team.teamRecord(), seed, league.rosters().size(),
                race.playoffTeams(), seed <= race.playoffTeams(),
                spotForEveryone ? 0 : race.margin(team), weeksLeft * gamesAWeek(league));
    }

    private static int weeksPlayed(LeagueWeek league, RosterSnapshot team) {
        if (finished(league)) {
            return league.lastRegularWeek().orElseThrow();
        }
        if (oddTeams(league)) {
            return weeksGoneByCalendar(league);
        }
        return firstWeek(league) - 1 + team.teamRecord().games() / gamesAWeek(league);
    }

    private static int weeksGoneByCalendar(LeagueWeek league) {
        SeasonWeek now = league.week().seasonWeek().orElseThrow();
        int lastWeek = league.lastRegularWeek().orElseThrow();
        if (now.beforeTheSeason()) {
            return 0;
        }
        return afterWeek(now, lastWeek) ? lastWeek : now.number() - 1;
    }

    /**
     * Returns whether the league's season is behind it. Sleeper starts each
     * season with empty records, so games counted while the NFL is between
     * seasons are last season's.
     */
    private static boolean finished(LeagueWeek league) {
        return anyGamesCounted(league)
                && (LeagueStatus.fromSleeper(league.league().status()) == LeagueStatus.COMPLETE
                        || league.week().seasonWeek().orElseThrow().beforeTheSeason());
    }

    private static boolean drafted(LeagueWeek league) {
        LeagueStatus status = LeagueStatus.fromSleeper(league.league().status());
        return status != LeagueStatus.PRE_DRAFT && status != LeagueStatus.DRAFTING;
    }

    private static boolean yetToStart(LeagueWeek league, Instant now) {
        int firstWeek = firstWeek(league);
        return firstWeek > 1 && drafted(league) && !anyGamesCounted(league)
                && league.week().seasonWeek().filter(week -> week.beforeTheSeason()
                        || week.number() <= firstWeek && !underway(league, firstWeek - 1, now))
                        .isPresent();
    }

    private static boolean anyGamesCounted(LeagueWeek league) {
        return league.rosters().stream().anyMatch(team -> team.teamRecord().games() > 0);
    }

    private static int firstWeek(LeagueWeek league) {
        return league.league().rules().season().firstWeek();
    }

    private static boolean oddTeams(LeagueWeek league) {
        return league.rosters().size() % 2 != 0;
    }

    private static int gamesAWeek(LeagueWeek league) {
        return league.league().rules().season().medianGames() ? 2 : 1;
    }

    private static boolean afterWeek(SeasonWeek week, int lastWeek) {
        return week.seasonType().equalsIgnoreCase("post")
                || !week.beforeTheSeason() && week.number() > lastWeek;
    }

    private static boolean underway(LeagueWeek league, int played, Instant now) {
        return league.week().seasonWeek().orElseThrow().number() == played + 1
                && league.week().games().map(GameWeek::schedule).orElse(List.of()).stream()
                        .anyMatch(game -> !now.isBefore(game.startTime()));
    }

    private static long seed(LeagueWeek league, int played) {
        SeasonWeek week = league.week().seasonWeek().orElseThrow();
        return 31L * (league.league().leagueId() + ":" + week.season()).hashCode() + played;
    }
}
