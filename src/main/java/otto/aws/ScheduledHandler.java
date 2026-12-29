package otto.aws;

import java.util.Map;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import otto.check.CheckResult;
import otto.check.CheckRunner;
import otto.market.MarketValueRefresh;
import otto.nflverse.DefenseVersusPositionBuilder;
import otto.nflverse.NflverseFeedService;
import otto.research.ResearchDiscovery;
import otto.research.TeamReports;
import otto.storage.JsonStore;
import otto.traces.Traces;
import otto.weather.GameWeatherRefresh;

/**
 * The scheduled entry point. Each EventBridge schedule names the
 * {@link ScheduledJob} it wants. The Lock Ladder, the weekly waiver Alert and
 * the 20-minute Done follow-up need no schedule of their own: they ride the
 * 1-minute Check and the Event Log.
 *
 * <p>One function serves every schedule, so one warm context serves them all.
 * Every run flushes the storage batch, whether or not it finished, so a run
 * that half succeeded still keeps what it learned.
 */
public class ScheduledHandler implements RequestHandler<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(ScheduledHandler.class);

    /** The field an EventBridge schedule sets to pick its job. */
    static final String JOB = "job";

    /**
     * The line the heartbeat alarm counts. A Check that ran is a Check
     * loop that is alive, whether or not the pre-draft cadence let it
     * do any work, so the marker sits outside that branch.
     */
    static final String HEARTBEAT = "heartbeat check-completed";

    /**
     * Lambda constructs the handler during the init phase, so this is
     * what puts a started application inside the SnapStart snapshot.
     * Without it the context would be built during the first
     * invocation of every execution environment instead.
     */
    public ScheduledHandler() {
        OttoRuntime.warmUp();
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        String job = String.valueOf(event.getOrDefault(JOB, ScheduledJob.CHECK.jobName()));
        ScheduledJob scheduled = ScheduledJob.of(job);
        return StoredRun.storing(OttoRuntime.bean(JsonStore.class),
                OttoRuntime.bean(Traces.class), () -> run(scheduled));
    }

    private String run(ScheduledJob job) {
        return switch (job) {
            case CHECK -> check();
            case NFLVERSE_FEEDS -> nflverseFeeds();
            case DEFENSE_VERSUS_POSITION -> defenseVersusPosition();
            case RESEARCH -> research();
            case TEAM_REPORTS -> teamReports();
            case MARKET_VALUES -> marketValues();
            case GAME_WEATHER -> gameWeather();
        };
    }

    private String check() {
        CheckResult result = OttoRuntime.bean(CheckRunner.class).runCheck();
        log.info(HEARTBEAT);
        if (result.skipped()) {
            return "Check skipped by pre-draft cadence";
        }
        return "Check done: %d new events, %d alerts sent"
                .formatted(result.newEvents().size(), result.alertsSent().size());
    }

    private String nflverseFeeds() {
        return "nflverse feeds: "
                + OttoRuntime.bean(NflverseFeedService.class).updateIfDue().summary();
    }

    private String defenseVersusPosition() {
        OttoRuntime.bean(DefenseVersusPositionBuilder.class).build();
        return "defense-versus-position built";
    }

    private String research() {
        return "research: " + OttoRuntime.bean(ResearchDiscovery.class).discover();
    }

    private String marketValues() {
        return "market values: " + OttoRuntime.bean(MarketValueRefresh.class).refresh();
    }

    private String gameWeather() {
        return "game weather: " + OttoRuntime.bean(GameWeatherRefresh.class).refresh();
    }

    private String teamReports() {
        return "team reports: " + OttoRuntime.bean(TeamReports.class).poll();
    }
}
