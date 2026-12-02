package otto.alerts;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JavaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.sleeper.SourceResult;
import otto.storage.JsonStore;
import otto.storage.OttoJson;

/**
 * Tells the operator when a data source breaks and when it is back.
 * The user never hears about an outage from here: advice that is
 * missing data says so where the user reads that advice.
 *
 * <p>Each source has at most one open outage, kept in a document every
 * league shares, so the operator gets one message when a source goes
 * down and one when it answers again, however many Checks or leagues
 * see it. A message that could not be sent leaves the outage as it
 * was, and the next report tries again.
 */
@Component
public class SelfReportService {

    private static final Logger log = LoggerFactory.getLogger(SelfReportService.class);

    /** Shared by every league: an outage is the same outage whichever league saw it. */
    private static final String DOCUMENT = "source-outages";

    private static final JavaType OUTAGES_TYPE = OttoJson.MAPPER.getTypeFactory()
            .constructMapType(LinkedHashMap.class, String.class, Outage.class);

    /**
     * How long an open outage may go without failing again before it is
     * closed as quiet. Some sources are named by the week they cover, so
     * last week's projections are never asked for again and would
     * otherwise stay open forever. Three days outlasts the nightly
     * defense build, the slowest source to retry.
     */
    private static final Duration QUIET_AFTER = Duration.ofDays(3);

    private static final String DOWN_SUBJECT = "Otto: a data source is down";
    private static final String BACK_SUBJECT = "Otto: a data source is back";
    private static final String QUIET_SUBJECT = "Otto: a data source has gone quiet";

    private final JsonStore store;
    private final OperatorAlerts operator;
    private final Clock clock;

    public SelfReportService(JsonStore store, OperatorAlerts operator, Clock clock) {
        this.store = store;
        this.operator = operator;
        this.clock = clock;
    }

    /**
     * One source's open outage.
     *
     * @param since when it was first reported
     * @param lastFailed when it last failed, which the quiet period counts from
     * @param reason the error it first gave
     */
    record Outage(Instant since, Instant lastFailed, String reason) {
    }

    /**
     * Reports a failed call, and an ok answer from a named source as that
     * source being up. An ok result that names no source is left alone.
     */
    public void reportIfUnavailable(SourceResult<?> result) {
        switch (result) {
            case SourceResult.Unavailable<?> unavailable ->
                report(unavailable.source(), unavailable.reason());
            case SourceResult.Ok<?> ok when ok.source() != null -> recovered(ok.source());
            case SourceResult.Ok<?> _ -> {
            }
        }
    }

    /**
     * Records that the source failed. The operator hears about it on the
     * first failure of an outage only.
     *
     * <p>Side effects: writes the shared outage document, and may send an
     * operator message.
     */
    public void report(String source, String reason) {
        Instant now = clock.instant();
        Map<String, Outage> outages = sweepOthers(read(), source, now);
        Outage open = outages.get(source);
        if (open != null) {
            outages.put(source, new Outage(open.since(), now, open.reason()));
        } else {
            String safeReason = Objects.requireNonNullElse(reason, "no detail");
            if (send(DOWN_SUBJECT, "%s stopped answering at %s. The error says: %s"
                    .formatted(source, now, safeReason))) {
                outages.put(source, new Outage(now, now, safeReason));
            }
        }
        store.write(DOCUMENT, outages);
    }

    /**
     * Records that the source answered. An open outage ends, and the
     * operator hears that the source is back.
     *
     * <p>Side effects: when an outage closes, writes the shared outage
     * document and sends an operator message.
     */
    public void recovered(String source) {
        Map<String, Outage> stored = read();
        Instant now = clock.instant();
        Map<String, Outage> outages = sweepOthers(stored, source, now);
        Outage open = outages.get(source);
        if (open != null && send(BACK_SUBJECT, "%s is answering again as of %s. It was down since %s."
                .formatted(source, now, open.since()))) {
            outages.remove(source);
        }
        if (!outages.equals(stored)) {
            store.write(DOCUMENT, outages);
        }
    }

    private Map<String, Outage> read() {
        return store.<Map<String, Outage>>read(DOCUMENT, OUTAGES_TYPE).orElseGet(Map::of);
    }

    /**
     * Returns the outages still open once the quiet ones are closed. The
     * source being reported on is left out: news of it is more exact.
     */
    private Map<String, Outage> sweepOthers(Map<String, Outage> stored, String reported,
            Instant now) {
        Map<String, Outage> open = new LinkedHashMap<>(stored);
        stored.forEach((source, outage) -> {
            if (!source.equals(reported) && outage.lastFailed().plus(QUIET_AFTER).isBefore(now)
                    && send(QUIET_SUBJECT, ("%s has not failed since %s. It may be back, or "
                            + "Otto may no longer ask it for anything.")
                            .formatted(source, outage.lastFailed()))) {
                open.remove(source);
            }
        });
        return open;
    }

    /** Returns whether the message went out. A failure logs an error, which the error alarm counts. */
    private boolean send(String subject, String body) {
        try {
            operator.send(subject, body);
            return true;
        } catch (RuntimeException e) {
            log.error("Cannot send the operator alert \"{}\": {}", subject, body, e);
            return false;
        }
    }
}
