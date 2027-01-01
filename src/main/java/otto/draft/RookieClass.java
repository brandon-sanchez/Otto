package otto.draft;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.NameMatch;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.league.LeagueWeek;
import otto.lineup.PlayerPositions;
import otto.market.DynastyProcessValues;
import otto.market.MarketDay;
import otto.market.MarketFormat;
import otto.market.MarketValues;
import otto.nflverse.NflverseStore;
import otto.nflverse.Players;
import otto.sleeper.SourceResult;

/**
 * Builds one year's rookie class from what each source knows: values from
 * FantasyCalc, or from DynastyProcess until FantasyCalc lists the class, NFL
 * rounds from nflverse and the order players go in from Sleeper.
 */
@Component
class RookieClass {

    private final MarketValues market;
    private final NflverseStore nflverse;
    private final PlayerDirectoryStore directory;
    private final DraftOrder order;

    RookieClass(MarketValues market, NflverseStore nflverse, PlayerDirectoryStore directory,
            DraftOrder order) {
        this.market = market;
        this.nflverse = nflverse;
        this.directory = directory;
        this.order = order;
    }

    private record Listed(Optional<String> playerId, String name, String position, int value) {

        static String key(String position, String name) {
            return position + NameMatch.key(name);
        }
    }

    private record Values(List<Listed> rookies, long ageDays) {
    }

    /**
     * Returns the rookies a league's draft of that year can still take.
     *
     * <p>Side effects: at most one request a day to each value source and to
     * Sleeper for draft positions.
     *
     * @param format the dynasty format the league's values are read in
     * @param taken the players this draft has already used
     * @return the rookies left, empty while the class isn't on a list yet, or
     *         unavailable when no value list can be read
     */
    SourceResult<Optional<PlayerPool>> read(LeagueWeek league, MarketFormat format, int year,
            Set<String> taken, Instant now) {
        return values(format, year, now).flatMap(values -> new SourceResult.Ok<>(
                values.rookies().size() < format.teams() ? Optional.empty()
                        : Optional.of(pool(league, year, format, values, taken, now))));
    }

    private PlayerPool pool(LeagueWeek league, int year, MarketFormat format, Values values,
            Set<String> taken, Instant now) {
        Set<String> gone = new HashSet<>(taken);
        league.rosters().forEach(roster -> List.of(roster.players(), roster.reserve(),
                roster.taxi()).forEach(gone::addAll));
        Map<String, Players.Player> drafted = nflDraft(year);
        List<Prospect> left = values.rookies().stream()
                .filter(rookie -> rookie.playerId().filter(gone::contains).isEmpty())
                .map(rookie -> prospect(rookie, Optional.ofNullable(
                        drafted.get(NameMatch.key(rookie.name())))))
                .toList();
        DraftOrder.Ordered ordered = order.of(left, String.valueOf(year), format, now);
        return new PlayerPool(ordered.players(), true, taken.isEmpty(), ordered.known(),
                !drafted.isEmpty(), values.ageDays());
    }

    private static Prospect prospect(Listed rookie, Optional<Players.Player> pick) {
        return new Prospect(rookie.playerId(), pick.map(Players.Player::name)
                .orElse(rookie.name()), rookie.position(), rookie.value(),
                pick.map(player -> player.draft().round()), 0);
    }

    private SourceResult<Values> values(MarketFormat format, int year, Instant now) {
        SourceResult<MarketValues.Listing<MarketDay>> first = market.fantasyCalc(format, now);
        SourceResult<MarketValues.Listing<DynastyProcessValues>> second =
                market.dynastyProcess(now);
        Map<String, String> ids = idsOfUniquelyNamedRookies();
        Optional<Values> dynastyProcess = second
                instanceof SourceResult.Ok<MarketValues.Listing<DynastyProcessValues>> ok
                        ? Optional.of(dynastyProcess(ok.value(), ids, format, year))
                        : Optional.empty();
        Set<String> knownClass = dynastyProcess.stream()
                .flatMap(values -> values.rookies().stream())
                .map(rookie -> Listed.key(rookie.position(), rookie.name()))
                .collect(Collectors.toSet());
        if (first instanceof SourceResult.Ok<MarketValues.Listing<MarketDay>> ok) {
            Values fantasyCalc = fantasyCalc(ok.value(), ids, year, knownClass);
            int listed = fantasyCalc.rookies().size();
            boolean listsEnough = listed >= format.teams() && listed * 2 >= knownClass.size();
            if (dynastyProcess.isEmpty() || listsEnough) {
                return new SourceResult.Ok<>(fantasyCalc);
            }
        }
        return dynastyProcess.<SourceResult<Values>>map(SourceResult.Ok::new)
                .orElseGet(() -> new SourceResult.Unavailable<>("trade values",
                        "neither FantasyCalc nor DynastyProcess has answered"));
    }

    private static Values fantasyCalc(MarketValues.Listing<MarketDay> listing,
            Map<String, String> ids, int year, Set<String> knownClass) {
        return new Values(listing.values().players().stream()
                .filter(player -> PlayerPositions.SKILL.contains(player.position()))
                .filter(player -> player.draftYear().map(drafted -> drafted == year)
                        .orElseGet(() -> knownClass.contains(
                                Listed.key(player.position(), player.name()))))
                .map(player -> new Listed(player.sleeperId().or(() -> Optional.ofNullable(ids.get(
                        Listed.key(player.position(), player.name())))), player.name(),
                        player.position(), player.value()))
                .toList(), listing.ageDays());
    }

    private static Values dynastyProcess(MarketValues.Listing<DynastyProcessValues> listing,
            Map<String, String> ids, MarketFormat format, int year) {
        return new Values(listing.values().rows().stream()
                .filter(row -> PlayerPositions.SKILL.contains(row.position())
                        && row.draftYear().filter(drafted -> drafted == year).isPresent())
                .map(row -> new Listed(Optional.ofNullable(ids.get(Listed.key(row.position(),
                        row.name()))), row.name(), row.position(),
                        row.value(format.quarterbacks())))
                .toList(), listing.ageDays());
    }

    private Map<String, String> idsOfUniquelyNamedRookies() {
        Map<String, List<String>> named = directory.read().map(PlayerDirectory::players)
                .orElse(Map.of()).values().stream()
                .filter(player -> player.rookie().orElse(true))
                .collect(Collectors.groupingBy(
                        player -> Listed.key(player.position(), player.fullName()),
                        Collectors.mapping(DirectoryPlayer::playerId, Collectors.toList())));
        Map<String, String> ids = new HashMap<>();
        named.forEach((name, players) -> {
            if (players.size() == 1) {
                ids.put(name, players.getFirst());
            }
        });
        return ids;
    }

    private Map<String, Players.Player> nflDraft(int year) {
        return nflverse.players().map(Players::rows).orElse(List.of()).stream()
                .filter(player -> player.draft() != null && player.draft().year() == year)
                .collect(Collectors.toMap(player -> NameMatch.key(player.name()),
                        Function.identity(), (one, other) -> one));
    }
}
