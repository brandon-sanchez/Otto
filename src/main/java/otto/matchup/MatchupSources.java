package otto.matchup;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import otto.directory.PlayerDirectoryStore;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayerUsage;
import otto.storage.JsonStore;

/**
 * Every matchup source read from one copy of the store: the stored
 * nflverse documents and the player directory, and the models derived
 * from them. Each derived model is built the first time it is asked for
 * and then kept, so one advice run or one league-rank answer builds
 * {@link PlayerUsage}, {@link PressureRates} and the rest once however
 * many players and stats it covers, and every fact agrees with the same
 * copy of each source.
 *
 * <p>Open one per piece of work with {@link MatchupSourcesFactory#open()}
 * and drop it after. An instance is not safe for use by more than one
 * thread at a time.
 */
public final class MatchupSources {

    private final NflverseStore store;
    private final PlayerDirectoryStore directory;
    private final LeagueRankings rankings;
    private final DefensiveStarters starters;
    private final LastSeasonContext lastSeason;

    private Optional<PlayerUsage> usage;
    private Optional<PressureRates> pressureRates;
    private final Map<WeekSpan, Optional<BlitzRates>> blitzRates = new HashMap<>();
    private final Map<WeekSpan, Optional<LeaguePlays>> plays = new HashMap<>();
    private RushingContact rushingContact;
    private Optional<ScheduleStrength> scheduleStrength;
    private Optional<RouteEstimates> routes;
    private Optional<PersonnelEstimates> personnel;

    MatchupSources(JsonStore snapshot) {
        this.store = new NflverseStore(snapshot);
        this.directory = new PlayerDirectoryStore(snapshot);
        this.rankings = new LeagueRankings(this);
        this.starters = new DefensiveStarters(store, directory);
        this.lastSeason = new LastSeasonContext(store);
    }

    /** Returns the stored nflverse documents, read through this copy. */
    public NflverseStore store() {
        return store;
    }

    /** Returns the league rankings over these sources. */
    public LeagueRankings rankings() {
        return rankings;
    }

    /** Returns each defense's starters and their designations. */
    public DefensiveStarters starters() {
        return starters;
    }

    /** Returns last season's coverage and dropback participation. */
    public LastSeasonContext lastSeason() {
        return lastSeason;
    }

    /** Returns every player's weekly usage; empty when no weekly stats are stored. */
    public Optional<PlayerUsage> usage() {
        if (usage == null) {
            usage = PlayerUsage.from(store);
        }
        return usage;
    }

    /**
     * Returns the pressure rates; empty when a PFR file, the play-by-play
     * or the player register is not stored, or they cover different seasons.
     */
    public Optional<PressureRates> pressureRates() {
        if (pressureRates == null) {
            pressureRates = store.pfrDefense().flatMap(defense -> store.pfrPassing()
                    .flatMap(passing -> store.playByPlay()
                            .flatMap(plays -> store.players()
                                    .flatMap(players -> PressureRates.of(defense, passing, plays,
                                            players)))));
        }
        return pressureRates;
    }

    /**
     * Returns the blitz rates; empty when the play-by-play, the charting
     * or the player register is not stored, or they cover different seasons.
     */
    public Optional<BlitzRates> blitzRates() {
        return blitzRates(WeekSpan.SEASON);
    }

    /** Returns the blitz rates over a span of weeks; empty as {@link #blitzRates()} is. */
    public Optional<BlitzRates> blitzRates(WeekSpan span) {
        return blitzRates.computeIfAbsent(span, weeks -> store.playByPlay()
                .flatMap(held -> store.ftnCharting().flatMap(charting -> store.players()
                        .flatMap(players -> BlitzRates.of(held, charting, players, weeks)))));
    }

    /**
     * Returns every team's plays over a span of weeks; empty when no
     * play-by-play is stored or it holds no play in the span.
     */
    public Optional<LeaguePlays> plays(WeekSpan span) {
        return plays.computeIfAbsent(span, weeks -> store.playByPlay()
                .map(held -> LeaguePlays.of(held, store.ftnCharting(), weeks))
                .filter(league -> league.weeks() != null));
    }

    /**
     * Returns the last {@value WeekSpan#RECENT_WEEKS} weeks the
     * play-by-play holds; empty when it holds no more than that, because
     * the season to date then covers the same weeks.
     */
    public Optional<WeekSpan> recentWeeks() {
        OptionalInt latest = store.playByPlay().map(PlayByPlay::latestWeek)
                .orElse(OptionalInt.empty());
        return latest.isPresent() && latest.getAsInt() > WeekSpan.RECENT_WEEKS
                ? Optional.of(WeekSpan.recent(latest.getAsInt())) : Optional.empty();
    }

    /** Returns each runner's and each defense's contact figures. */
    public RushingContact rushingContact() {
        if (rushingContact == null) {
            rushingContact = RushingContact.from(store);
        }
        return rushingContact;
    }

    /**
     * Returns each team's remaining-schedule ratings; empty when no
     * schedule or no defense-versus-position table is stored.
     */
    public Optional<ScheduleStrength> scheduleStrength() {
        if (scheduleStrength == null) {
            scheduleStrength = store.schedule().flatMap(schedule -> store.defenseVersusPosition()
                    .map(defenses -> ScheduleStrength.rate(schedule, defenses)));
        }
        return scheduleStrength;
    }

    /** Returns this season's estimated routes; empty when no weekly stats are stored. */
    public Optional<RouteEstimates> routes() {
        if (routes == null) {
            routes = usage().map(usage -> RouteEstimates.from(store, usage));
        }
        return routes;
    }

    /** Returns each team's estimated personnel groupings; empty when no snap counts are stored. */
    public Optional<PersonnelEstimates> personnel() {
        if (personnel == null) {
            personnel = PersonnelEstimates.from(store);
        }
        return personnel;
    }
}
