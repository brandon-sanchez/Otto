package otto.check;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.OttoProperties;
import otto.alerts.AlertService;
import otto.alerts.RoleSlipAdvice;
import otto.alerts.SelfReportService;
import otto.alerts.VerificationService;
import otto.board.BoardComparison;
import otto.board.BoardRouting;
import otto.board.SentWaiverBoard;
import otto.board.WaiverBoardService;
import otto.claims.ClaimRound;
import otto.directory.PlayerDirectoryService;
import otto.directory.PlayerDirectoryStore;
import otto.events.Event;
import otto.events.EventLog;
import otto.followed.FollowedLeague;
import otto.followed.FollowedLeagues;
import otto.habits.HabitLedger;
import otto.league.LeagueWeek;
import otto.lineup.LeagueScoring;
import otto.lineup.Slot;
import otto.model.ModelChain;
import otto.scope.LeagueScope;
import otto.sleeper.SleeperAdapter;
import otto.sleeper.SourceResult;
import otto.snapshot.LeagueStatus;
import otto.snapshot.Snapshot;
import otto.snapshot.SnapshotBuilder;
import otto.snapshot.SnapshotDiffer;
import otto.snapshot.SnapshotStore;
import otto.waivers.ScoredBoard;
import otto.waivers.WaiverAlertService;
import otto.watchlist.WatchlistWatcher;

/**
 * One Check: the deterministic pipeline entry point. Scheduled in
 * production; invoked directly by wire-seam tests.
 *
 * <p>The Check's model runs share one budget (see
 * {@link ModelChain#withinCheck}). Once it cannot fit another run, the
 * Alerts and the waiver board still waiting are left for the next
 * Check, and the steps that call no model still run.
 *
 * <p>One Check covers every followed league, one at a time, each bound
 * in {@link LeagueScope} while it runs. The leagues share the model
 * budget, and the league that goes first moves one place along the
 * list each minute, so no league is always the one left short.
 */
@Component
public class CheckRunner {

    private static final Logger log = LoggerFactory.getLogger(CheckRunner.class);

    private final PlayerDirectoryService directoryService;
    private final PlayerDirectoryStore directoryStore;
    private final SleeperAdapter sleeper;
    private final SnapshotBuilder snapshotBuilder;
    private final SnapshotDiffer snapshotDiffer;
    private final SnapshotStore snapshotStore;
    private final WeekFactsBuilder weekFactsBuilder;
    private final LastCheckStore stateStore;
    private final EventLog eventLog;
    private final AlertService alertService;
    private final WaiverAlertService waiverAlertService;
    private final WaiverBoardService waiverBoard;
    private final RoleSlipAdvice roleSlipAdvice;
    private final BoardComparison boardComparison;
    private final BoardRouting routing;
    private final VerificationService verificationService;
    private final WatchlistWatcher watchlistWatcher;
    private final HabitLedger habits;
    private final SelfReportService selfReport;
    private final ModelChain models;
    private final FollowedLeagues leagues;
    private final Clock clock;
    private final Duration preDraftCheckInterval;

    public CheckRunner(PlayerDirectoryService directoryService,
            PlayerDirectoryStore directoryStore, SleeperAdapter sleeper,
            SnapshotBuilder snapshotBuilder, SnapshotDiffer snapshotDiffer,
            SnapshotStore snapshotStore, WeekFactsBuilder weekFactsBuilder,
            LastCheckStore stateStore, EventLog eventLog,
            AlertService alertService, WaiverAlertService waiverAlertService,
            WaiverBoardService waiverBoard, BoardComparison boardComparison,
            BoardRouting routing, RoleSlipAdvice roleSlipAdvice,
            VerificationService verificationService,
            WatchlistWatcher watchlistWatcher, HabitLedger habits, SelfReportService selfReport,
            ModelChain models, FollowedLeagues leagues, Clock clock,
            OttoProperties properties) {
        this.directoryService = directoryService;
        this.directoryStore = directoryStore;
        this.sleeper = sleeper;
        this.snapshotBuilder = snapshotBuilder;
        this.snapshotDiffer = snapshotDiffer;
        this.snapshotStore = snapshotStore;
        this.weekFactsBuilder = weekFactsBuilder;
        this.stateStore = stateStore;
        this.eventLog = eventLog;
        this.alertService = alertService;
        this.waiverAlertService = waiverAlertService;
        this.waiverBoard = waiverBoard;
        this.roleSlipAdvice = roleSlipAdvice;
        this.boardComparison = boardComparison;
        this.routing = routing;
        this.verificationService = verificationService;
        this.watchlistWatcher = watchlistWatcher;
        this.habits = habits;
        this.selfReport = selfReport;
        this.models = models;
        this.leagues = leagues;
        this.clock = clock;
        this.preDraftCheckInterval = properties.preDraftCheckInterval();
    }

    /**
     * Runs one Check.
     *
     * <p>Side effects: Sleeper reads, model calls within the Check's
     * budget, Telegram messages, and the Snapshot, Event Log, Decision
     * Record and last-check writes, for each followed league; and when
     * it is due, a read of the owner's league list.
     *
     * @throws RuntimeException the first league's failure, raised once
     *         every other league has had its turn
     */
    public CheckResult runCheck() {
        return models.withinCheck(this::checkEveryLeague);
    }

    private CheckResult checkEveryLeague() {
        Instant now = clock.instant();
        leagues.refreshIfDue();
        Directory directory = new Directory();
        List<CheckResult> results = new ArrayList<>();
        RuntimeException failure = null;
        for (FollowedLeague league : inTurn(leagues.followed(), now)) {
            try {
                results.add(LeagueScope.call(league.leagueId(), () -> check(now, directory)));
            } catch (RuntimeException e) {
                log.error("The Check of league {} failed; the other leagues still run",
                        league.leagueId(), e);
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        if (results.stream().allMatch(CheckResult::skipped)) {
            return CheckResult.skippedByCadence();
        }
        return new CheckResult(false, directory.update(),
                results.stream().flatMap(result -> result.newEvents().stream()).toList(),
                results.stream().flatMap(result -> result.alertsSent().stream()).toList());
    }

    private static List<FollowedLeague> inTurn(List<FollowedLeague> followed, Instant now) {
        int first = (int) Math.floorMod(now.getEpochSecond() / 60, followed.size());
        List<FollowedLeague> ordered = new ArrayList<>(followed.subList(first, followed.size()));
        ordered.addAll(followed.subList(0, first));
        return ordered;
    }

    /**
     * The Player Directory is shared by every league, so one Check
     * updates it once, for the first league that gets past the pre-draft
     * cadence.
     */
    private final class Directory {

        private PlayerDirectoryService.Update update;

        PlayerDirectoryService.Update updateIfDue() {
            if (update == null) {
                update = directoryService.updateIfDue();
                switch (update) {
                    case PlayerDirectoryService.Update.Unavailable unavailable ->
                        selfReport.report(unavailable.source(), unavailable.reason());
                    case PlayerDirectoryService.Update.Current _ ->
                        selfReport.recovered(PlayerDirectoryService.SOURCE);
                    case PlayerDirectoryService.Update.Skipped _ -> {
                    }
                }
            }
            return update;
        }

        PlayerDirectoryService.Update update() {
            return update == null ? new PlayerDirectoryService.Update.Skipped() : update;
        }
    }

    private CheckResult check(Instant now, Directory directories) {
        Optional<LastCheck> state = stateStore.read();
        SourceResult<SleeperAdapter.League> league = sleeper.league();
        selfReport.reportIfUnavailable(league);
        if (withinPreDraftCadence(state, now) && shouldKeepPreDraftCadence(league)) {
            return CheckResult.skippedByCadence();
        }

        PlayerDirectoryService.Update directory = directories.updateIfDue();

        SnapshotStage stage = snapshotStage(now, league);
        // Most Alerts fire only in season: a draft would otherwise Snipe on
        // every pick. Before the draft, only a dynasty outlook does.
        List<Event> alerts = new ArrayList<>();
        List<Event> newEvents = new ArrayList<>(stage.newDiffEvents());
        Optional<Snapshot> inSeason = stage.snapshot()
                .filter(snapshot -> snapshot.leagueStatus() == LeagueStatus.IN_SEASON);
        if (inSeason.isPresent()) {
            WeekFacts week = weekFactsBuilder.build(stage.league());
            newEvents.addAll(watchlistWatcher.observe(week, now));
            LeagueWeek leagueWeek = new LeagueWeek(stage.league(), inSeason.get(), week);
            Optional<ClaimRound> round = ClaimRound.next(stage.league(), now);
            ScoredBoard scored = waiverAlertService.scoredBoard(leagueWeek, now);
            try {
                alerts.addAll(alertService.process(leagueWeek));
                if (round.isPresent()) {
                    if (round.get().open()) {
                        roleSlipAdvice.reviewHeld(leagueWeek, now);
                    }
                    if (routing.sent() == SentWaiverBoard.SCORED) {
                        waiverAlertService.considerWaiverAlert(round.get(), scored)
                                .ifPresent(alerts::add);
                    }
                    waiverBoard.considerBoard(leagueWeek, round.get()).ifPresent(alerts::add);
                }
            } catch (ModelChain.OutOfCheckTime e) {
                log.info("The Check has no model time left; the next Check sends the rest");
            }
            round.ifPresent(open -> boardComparison.considerBaselines(leagueWeek, open, scored));
            boardComparison.considerJudging(stage.league().leagueId(), now);
            verificationService.verify(inSeason.get(), week, now);
            habits.update(stage.league(), inSeason.get(), week, now);
        }
        stage.snapshot().filter(snapshot -> snapshot.leagueStatus() == LeagueStatus.PRE_DRAFT)
                .ifPresent(snapshot -> alerts.addAll(alertService.processOffseason(
                        new LeagueWeek(stage.league(), snapshot, WeekFacts.unavailable(
                                new LeagueScoring(stage.league().scoringSettings()), Slot.startingSlots(
                                        stage.league().rosterPositions()))))));

        LeagueStatus leagueStatus = stage.snapshot().map(Snapshot::leagueStatus)
                .or(() -> state.map(LastCheck::leagueStatus))
                .orElse(LeagueStatus.UNKNOWN);
        stateStore.write(new LastCheck(now, leagueStatus));
        return new CheckResult(false, directory, List.copyOf(newEvents), alerts);
    }

    private boolean withinPreDraftCadence(Optional<LastCheck> state, Instant now) {
        return state.isPresent()
                && state.get().leagueStatus() == LeagueStatus.PRE_DRAFT
                && Duration.between(state.get().lastCheckAt(), now)
                        .compareTo(preDraftCheckInterval) < 0;
    }

    private boolean shouldKeepPreDraftCadence(SourceResult<SleeperAdapter.League> league) {
        return !(league instanceof SourceResult.Ok<SleeperAdapter.League> ok)
                || LeagueStatus.fromSleeper(ok.value().status()) == LeagueStatus.PRE_DRAFT;
    }

    private record SnapshotStage(Optional<Snapshot> snapshot, SleeperAdapter.League league,
            List<Event> newDiffEvents) {
    }

    private SnapshotStage snapshotStage(Instant now,
            SourceResult<SleeperAdapter.League> league) {
        SourceResult<List<SleeperAdapter.Roster>> rosters = sleeper.rosters();
        SourceResult<List<SleeperAdapter.LeagueUser>> users = sleeper.users();
        selfReport.reportIfUnavailable(rosters);
        selfReport.reportIfUnavailable(users);
        if (!(league instanceof SourceResult.Ok<SleeperAdapter.League> leagueOk)
                || !(rosters instanceof SourceResult.Ok<List<SleeperAdapter.Roster>> rostersOk)
                || !(users instanceof SourceResult.Ok<List<SleeperAdapter.LeagueUser>> usersOk)) {
            return new SnapshotStage(Optional.empty(), null, List.of());
        }

        Snapshot current = snapshotBuilder.build(now, leagueOk.value(),
                rostersOk.value(), usersOk.value(), directoryStore.read());
        Optional<Snapshot> previous = snapshotStore.advance(current);
        List<SleeperAdapter.LeagueTransaction> transactions =
                leagueTransactions(leagueOk.value());

        List<Event> appended = new ArrayList<>();
        for (Event event : snapshotDiffer.diff(previous, current, transactions, now)) {
            if (eventLog.append(event)) {
                appended.add(event);
            }
        }
        return new SnapshotStage(Optional.of(current), leagueOk.value(), appended);
    }

    /**
     * The completed transactions a trade or a drop comes from. Only an
     * in-season league reads them: before a draft there is no league
     * activity to be aware of.
     *
     * The week before the current one is read as well. Sleeper files a
     * transaction under the week it happened in, and the week rolls over
     * on a Tuesday - so a trade agreed in the last minutes of a week
     * would drop out of view the moment the week advanced. Reading both
     * keeps it in view for as long as it is still news. The transaction
     * ids dedup through the Event Log, so the overlap costs nothing but
     * one conditional GET.
     *
     * A week that cannot be read yields none, and the Event Log keeps a
     * recovered feed from saying the same thing twice.
     */
    private List<SleeperAdapter.LeagueTransaction> leagueTransactions(
            SleeperAdapter.League league) {
        if (LeagueStatus.fromSleeper(league.status()) != LeagueStatus.IN_SEASON) {
            return List.of();
        }
        // WeekFactsBuilder reads and self-reports the same week, so a
        // failure here is already the user's news by the end of the Check.
        if (!(sleeper.nflState() instanceof SourceResult.Ok<SleeperAdapter.NflState> state)) {
            return List.of();
        }
        String season = state.value().season();
        int week = state.value().week();
        List<SleeperAdapter.LeagueTransaction> transactions = new ArrayList<>();
        if (week > 1) {
            transactions.addAll(transactionsFor(season, week - 1));
        }
        transactions.addAll(transactionsFor(season, week));
        return transactions;
    }

    private List<SleeperAdapter.LeagueTransaction> transactionsFor(String season, int week) {
        SourceResult<List<SleeperAdapter.LeagueTransaction>> transactions =
                sleeper.transactions(season, week);
        selfReport.reportIfUnavailable(transactions);
        return transactions instanceof SourceResult.Ok<
                List<SleeperAdapter.LeagueTransaction>> ok ? ok.value() : List.of();
    }
}
