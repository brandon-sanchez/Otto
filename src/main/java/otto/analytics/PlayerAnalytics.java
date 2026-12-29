package otto.analytics;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import otto.advice.EvidenceItem;
import otto.matchup.MatchupFacts;
import otto.matchup.MatchupSources;
import otto.matchup.MatchupSourcesFactory;
import otto.matchup.Position;
import otto.matchup.RankedStat;
import otto.nflverse.FeedId;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayerUsage;

/**
 * Everything Otto holds about a player for one week's recommendation,
 * each fact computed by code or unknown with its reason.
 *
 * <p>Figures from Pro Football Reference are left out, because its
 * <a href="https://www.sports-reference.com/data_use.html">data-use
 * terms</a> restrict prompting a model with them.
 */
@Component
public class PlayerAnalytics {

    private static final List<FeedId> PRO_FOOTBALL_REFERENCE = List.of(FeedId.PFR_DEFENSE,
            FeedId.PFR_PASSING, FeedId.RUSHING_ADVANCED_STATS);

    private static final Logger log = LoggerFactory.getLogger(PlayerAnalytics.class);

    private final MatchupSourcesFactory sources;
    private final MatchupFacts matchups;
    private final List<FactProvider> providers;
    private final GameFactProvider game;

    PlayerAnalytics(MatchupSourcesFactory sources, MatchupFacts matchups,
            List<FactProvider> providers, GameFactProvider game) {
        this.sources = sources;
        this.matchups = matchups;
        this.providers = List.copyOf(providers);
        this.game = game;
    }

    /**
     * Opens the stored sources for one week's recommendation. Each document
     * is read at most once however many players are asked about, so build
     * one per recommendation and drop it after.
     *
     * @param week the NFL week the recommendation is for; empty when it is
     *        not known, which leaves the matchup unknown
     * @param now when the sources are read
     */
    public Week forWeek(OptionalInt week, Instant now) {
        MatchupSources opened = sources.open();
        return new Week(opened, matchups.forWeek(week, now, opened), now);
    }

    /** One week's open sources. Not safe for use by more than one thread at a time. */
    public final class Week {

        private final MatchupSources opened;
        private final MatchupFacts.Week matchup;
        private final Instant now;

        private Week(MatchupSources opened, MatchupFacts.Week matchup, Instant now) {
            this.opened = opened;
            this.matchup = matchup;
            this.now = now;
        }

        /**
         * Returns everything Otto holds about one player. A kicker, a defense
         * or a player with no position gets only his team's game; every other
         * kind of fact is unknown.
         *
         * @param playerId the Sleeper player id
         * @param name his full name, as the advice writes it
         * @param position his position in Sleeper's code, or null when unknown
         * @param team his NFL team in Sleeper's codes, or null for a free agent
         */
        public PlayerFacts about(String playerId, String name, String position, String team) {
            List<PlayerFact> facts = Position.of(position)
                    .map(known -> new Subject(playerId, name, known, team, season(playerId),
                            matchup, opened, now))
                    .map(subject -> providers.stream()
                            .flatMap(provider -> provider.about(subject).stream())
                            .filter(PlayerAnalytics::mayReachAModel)
                            .toList())
                    .orElseGet(() -> Stream.concat(
                            nothingKept(position == null ? "Otto doesn't know his position"
                                    : "Otto keeps analytics only for QB, RB, WR and TE"),
                            game.about(playerId, team, matchup, now).stream()).toList());
            return new PlayerFacts(playerId, name, facts, now);
        }

        /**
         * As {@link #about}, for advice that goes out whether or not the
         * stored sources can be read. The weather is left out, because a
         * forecast that changes every hour would have the same advice
         * written again every hour.
         *
         * @return his facts as evidence; when a source can't be read, one
         *         item saying so, with the failure logged as an error
         */
        public List<EvidenceItem> evidenceAbout(String playerId, String name, String position,
                String team) {
            return evidenceAbout(playerId, name, position, team,
                    EnumSet.complementOf(EnumSet.of(PlayerFact.Kind.WEATHER)));
        }

        /** As {@link #evidenceAbout(String, String, String, String)}, for some kinds of fact. */
        public List<EvidenceItem> evidenceAbout(String playerId, String name, String position,
                String team, Set<PlayerFact.Kind> kinds) {
            return orUnreadable(playerId, name,
                    () -> about(playerId, name, position, team).only(kinds).evidence());
        }

        /**
         * As {@link #evidenceAbout(String, String, String, String)}, for one
         * option among many: only his opponent, how that defense ranks against
         * his position and his rank on his position's lead usage stat.
         */
        public List<EvidenceItem> briefEvidenceAbout(String playerId, String name,
                String position, String team) {
            return orUnreadable(playerId, name,
                    () -> matchup.briefAbout(playerId, name, position, team).stream()
                            .filter(PlayerAnalytics::mayReachAModel)
                            .toList());
        }

        private List<EvidenceItem> orUnreadable(String playerId, String name,
                Supplier<List<EvidenceItem>> read) {
            try {
                return read.get();
            } catch (RuntimeException e) {
                log.error("Cannot read what Otto has stored about player {}; the advice goes on "
                        + "without it", playerId, e);
                return new PlayerFacts(playerId, name, List.of(new PlayerFact.Unknown(
                        PlayerFact.Kind.USAGE, "analytics",
                        "Otto can't read the stats it has stored")), now).evidence();
            }
        }

        private Subject.Season season(String playerId) {
            Optional<PlayerUsage> usage = opened.usage();
            if (usage.isEmpty()) {
                return new Subject.Season.NoGames("Otto has no weekly stats stored");
            }
            Optional<String> gsisId = opened.store().playerIds()
                    .flatMap(ids -> ids.gsisFor(playerId));
            if (gsisId.isEmpty()) {
                return new Subject.Season.NoGames(MatchupFactProvider.UNMATCHED);
            }
            List<PlayerUsage.Game> games = usage.get().games(gsisId.get());
            return games.isEmpty()
                    ? new Subject.Season.NoGames("no stored source lists a game for him in "
                            + usage.get().season())
                    : new Subject.Season.Played(usage.get().season(),
                            usage.get().priorSeasonFinal(), games);
        }
    }

    static boolean fromProFootballReference(RankedStat stat) {
        return !Collections.disjoint(stat.feeds(), PRO_FOOTBALL_REFERENCE);
    }

    private static boolean mayReachAModel(PlayerFact fact) {
        return !(fact instanceof PlayerFact.Known known) || mayReachAModel(known.item());
    }

    private static boolean mayReachAModel(EvidenceItem item) {
        return PRO_FOOTBALL_REFERENCE.stream()
                .map(feed -> NflverseStore.source(List.of(feed)).substring("nflverse:".length()))
                .noneMatch(item.source()::contains);
    }

    private static Stream<PlayerFact> nothingKept(String reason) {
        return Arrays.stream(PlayerFact.Kind.values())
                .filter(kind -> kind != PlayerFact.Kind.GAME && kind != PlayerFact.Kind.WEATHER)
                .map(kind -> new PlayerFact.Unknown(kind, reason));
    }
}
