package otto.analytics;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import org.springframework.stereotype.Component;

import otto.matchup.MatchupFacts;
import otto.matchup.MatchupSources;
import otto.matchup.MatchupSourcesFactory;
import otto.matchup.Position;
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

    /** How a model uses the facts, for the instructions of any advice written from them. */
    public static final String WEIGH_FACTS = """
            Weigh every fact in the evidence before you explain the call: how big each
            player's role is and which way it is heading, what he does with it, what he
            has scored against what his chances were worth, his tracking and charting
            figures, the matchup and the schedule ahead. Then mention only the two or
            three facts that decide it, in plain words, and leave the rest out. A bigger
            projection is one fact among them, never the whole reason when another fact
            explains it better. A value that starts with "unknown" is missing, not zero
            and not bad news: never build a reason on it.
            """;

    private static final List<FeedId> PRO_FOOTBALL_REFERENCE = List.of(FeedId.SNAP_COUNTS,
            FeedId.PFR_DEFENSE, FeedId.PFR_PASSING, FeedId.RUSHING_ADVANCED_STATS);

    private final MatchupSourcesFactory sources;
    private final MatchupFacts matchups;
    private final List<FactProvider> providers;

    PlayerAnalytics(MatchupSourcesFactory sources, MatchupFacts matchups,
            List<FactProvider> providers) {
        this.sources = sources;
        this.matchups = matchups;
        this.providers = List.copyOf(providers);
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
         * Returns everything Otto holds about one player. A kicker or a
         * defense has every kind of fact unknown.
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
                    .orElseGet(PlayerAnalytics::nothingKept);
            return new PlayerFacts(playerId, name, facts, now);
        }

        private Subject.Season season(String playerId) {
            Optional<PlayerUsage> usage = opened.usage();
            if (usage.isEmpty()) {
                return new Subject.Season.NoGames("Otto has no weekly stats stored");
            }
            Optional<String> gsisId = opened.store().playerIds()
                    .flatMap(ids -> ids.gsisFor(playerId));
            if (gsisId.isEmpty()) {
                return new Subject.Season.NoGames("Otto can't match him to nflverse's player ids");
            }
            List<PlayerUsage.Game> games = usage.get().games(gsisId.get());
            return games.isEmpty()
                    ? new Subject.Season.NoGames("no stored source lists a game for him in "
                            + usage.get().season())
                    : new Subject.Season.Played(usage.get().season(),
                            usage.get().priorSeasonFinal(), games);
        }
    }

    private static boolean mayReachAModel(PlayerFact fact) {
        return !(fact instanceof PlayerFact.Known known) || PRO_FOOTBALL_REFERENCE.stream()
                .map(feed -> NflverseStore.source(List.of(feed)).substring("nflverse:".length()))
                .noneMatch(known.item().source()::contains);
    }

    private static List<PlayerFact> nothingKept() {
        return Arrays.stream(PlayerFact.Kind.values())
                .<PlayerFact>map(kind -> new PlayerFact.Unknown(kind,
                        "Otto keeps analytics only for QB, RB, WR and TE"))
                .toList();
    }
}
