package otto.alerts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import otto.advice.AdviceAnswer;
import otto.advice.AdviceCheck;
import otto.advice.AdviceForm;
import otto.advice.AdvicePrompt;
import otto.advice.AnswerDelivery;
import otto.advice.BundlePlayer;
import otto.advice.CheckedAdvice;
import otto.advice.EvidenceBundle;
import otto.advice.EvidenceItem;
import otto.advice.FriendVoice;
import otto.advice.Ordinal;
import otto.advice.Prose;
import otto.advice.RankConvention;
import otto.directory.PlayerHealth;
import otto.league.LeagueShapes;
import otto.league.LeagueWeek;
import otto.records.Outcome;
import otto.records.RunKind;
import otto.research.PreSendResearch;
import otto.sleeper.SourceResult;
import otto.snapshot.RosterSnapshot;
import otto.snapshot.Snapshot;
import otto.team.LeagueProfile;
import otto.team.PositionProfile;
import otto.team.RatedPlayer;
import otto.team.TeamProfile;
import otto.team.TeamProfiler;
import otto.trade.LeagueTrade;
import otto.trade.RestOfSeason;
import otto.trade.RestOfSeasonProjections;

/**
 * Writes the few plain sentences under a trade Alert on why the trade
 * makes sense for each team. The model writes them from each team's
 * starters before and after the trade, position by position, and from
 * each player's place in his new lineup and his latest news; the advice
 * check holds them to that evidence. They are written only when they add
 * something: when at least one player the trade moved starts for the team
 * that received him.
 */
@Component
class TradeReasoning {

    private static final int MAX_LENGTH = 450;

    private static final String RUN_ID_PREFIX = "trade-alert-";

    private static final String SOURCE = "otto:trade-alert";

    private static final String INSTRUCTIONS = AdvicePrompt.preamble(
            "about a trade in their league", AdvicePrompt.Naming.LISTED_BY_FULL_NAME)
            + RankConvention.ADVICE_RULES + FriendVoice.RULE + """

            Code already shows the user who receives what and what the trade calculator
            says, above your message, so never repeat those lists or any trade value, and
            never say who won the trade. In one to three short sentences, say why the
            trade makes sense for each team, from the "need-" and "player-" items: what
            the team was short of, which player it received now starts for it, and whom
            he moves ahead of. When a "player-" item carries "latestReport", say what the
            news means for his role and credit "latestReportSource". Write each manager's
            name exactly as the evidence writes it, and call a manager "they", never "he"
            or "she". Skip a team the evidence gives no reason for. Stay under
            "maxLength" characters.
            """ + AdvicePrompt.answerShape(AdvicePrompt.Naming.LISTED_BY_FULL_NAME);

    private final RestOfSeasonProjections projections;
    private final TeamProfiler profiler;
    private final LeagueShapes shapes;
    private final PreSendResearch research;
    private final CheckedAdvice advice;
    private final AdviceForm<AdviceAnswer> form;

    TradeReasoning(RestOfSeasonProjections projections, TeamProfiler profiler,
            LeagueShapes shapes, PreSendResearch research, CheckedAdvice advice,
            AdviceCheck check) {
        this.projections = projections;
        this.profiler = profiler;
        this.shapes = shapes;
        this.research = research;
        this.advice = advice;
        this.form = AdviceForm.of(INSTRUCTIONS, check::check);
    }

    /**
     * Returns the checked sentences, or empty when they would add
     * nothing, the rest of the season cannot be priced, or no checked
     * answer came back.
     *
     * <p>Side effects: the rest-of-season projection reads, one news read
     * per player the trade moved, one or two model calls, and one Decision
     * Record of kind {@link RunKind#TRADE_ALERT}.
     *
     * @param transactionId the trade's Sleeper transaction id, which keys
     *        the Decision Record
     */
    Optional<String> explain(LeagueWeek league, LeagueTrade trade, String transactionId,
            Instant now) {
        List<LeagueTrade.Player> players = trade.moves().stream()
                .map(LeagueTrade.Move::piece)
                .flatMap(piece -> piece instanceof LeagueTrade.Player player
                        ? Stream.of(player) : Stream.empty())
                .toList();
        if (players.isEmpty()) {
            return Optional.empty();
        }
        LeagueWeek before = before(league, trade);
        Map<String, Double> perGame = switch (price(league, before)) {
            case SourceResult.Ok<RestOfSeason> ok -> TeamProfiler.perGame(ok.value());
            case SourceResult.Unavailable<RestOfSeason> _ -> Map.of();
        };
        if (perGame.isEmpty()) {
            return Optional.empty();
        }
        LeagueProfile after = profiler.profile(league, shapes.shape(league), perGame);
        LeagueProfile was = profiler.profile(before, shapes.shape(before), perGame);
        List<Starting> starting = players.stream()
                .flatMap(player -> starting(trade, player, after, was).stream())
                .toList();
        if (starting.isEmpty()) {
            return Optional.empty();
        }
        EvidenceBundle bundle = bundle(league, trade, players, starting, after, was, perGame,
                now);
        CheckedAdvice.Checked checked = advice.write(bundle, form, new CheckedAdvice.Run(
                        RUN_ID_PREFIX, List.of(league.league().leagueId(), transactionId),
                        RunKind.TRADE_ALERT, league.league(), List.of(), "trade reasoning"),
                now, AnswerDelivery.UNCHANGED);
        return checked.outcome() instanceof Outcome.Sent sent
                ? Optional.of(sent.message())
                : Optional.empty();
    }

    /**
     * A player the trade moved who starts for the team that received him.
     *
     * @param ahead of the players who started at his position for that
     *        team before the trade, the ones who no longer do
     */
    private record Starting(LeagueTrade.Player player, String team, List<RatedPlayer> aheadOf) {
    }

    private static Optional<Starting> starting(LeagueTrade trade, LeagueTrade.Player player,
            LeagueProfile after, LeagueProfile was) {
        String team = trade.moves().stream()
                .filter(move -> move.piece().equals(player))
                .map(LeagueTrade.Move::to)
                .findFirst()
                .orElse("");
        Optional<TeamProfile> now = profileOf(after, team);
        if (now.isEmpty() || now.get().lineup().stream()
                .noneMatch(rated -> rated.playerId().equals(player.playerId()))) {
            return Optional.empty();
        }
        List<RatedPlayer> aheadOf = profileOf(was, team).stream()
                .flatMap(profile -> profile.lineup().stream())
                .filter(rated -> rated.position().equals(player.position()))
                .filter(rated -> now.get().lineup().stream()
                        .noneMatch(kept -> kept.playerId().equals(rated.playerId())))
                .toList();
        return Optional.of(new Starting(player, team, aheadOf));
    }

    private static Optional<TeamProfile> profileOf(LeagueProfile profile, String manager) {
        return profile.teams().stream().filter(team -> team.manager().equals(manager))
                .findFirst();
    }

    private EvidenceBundle bundle(LeagueWeek league, LeagueTrade trade,
            List<LeagueTrade.Player> players, List<Starting> starting, LeagueProfile after,
            LeagueProfile was, Map<String, Double> perGame, Instant now) {
        List<EvidenceItem> evidence = new ArrayList<>();
        Map<String, String> summary = new LinkedHashMap<>();
        for (int index = 0; index < trade.managers().size(); index++) {
            String manager = trade.managers().get(index);
            summary.put("team" + (index + 1), manager);
        }
        evidence.add(item("trade", now, summary));
        for (int index = 0; index < trade.managers().size(); index++) {
            String manager = trade.managers().get(index);
            for (String position : positionsTouched(trade, manager)) {
                String id = "need-team%d-%s".formatted(index + 1,
                        position.toLowerCase(Locale.ROOT));
                needs(manager, position, after, was)
                        .ifPresent(facts -> evidence.add(item(id, now, facts)));
            }
        }
        Set<BundlePlayer> named = new LinkedHashSet<>();
        for (LeagueTrade.Player player : players) {
            evidence.add(item("player-" + player.playerId(), now,
                    playerFacts(league, trade, player, starting, perGame)));
            named.add(new BundlePlayer(player.playerId(), player.name(), Optional.empty()));
        }
        starting.stream().flatMap(start -> start.aheadOf().stream())
                .forEach(rated -> named.add(new BundlePlayer(rated.playerId(), rated.name(),
                        Optional.empty())));
        return new EvidenceBundle("Say in a few plain sentences why this trade in the "
                + "user's league makes sense for each team.", evidence, List.copyOf(named),
                List.of(), true, Optional.empty(), MAX_LENGTH, Optional.empty(), List.of(),
                List.of());
    }

    private static List<String> positionsTouched(LeagueTrade trade, String manager) {
        return Stream.concat(trade.receivedBy(manager).stream(), trade.sentBy(manager).stream())
                .flatMap(piece -> piece instanceof LeagueTrade.Player player
                        ? Stream.of(player.position()) : Stream.empty())
                .filter(LeagueProfile.POSITIONS::contains)
                .distinct()
                .sorted((a, b) -> LeagueProfile.POSITIONS.indexOf(a)
                        - LeagueProfile.POSITIONS.indexOf(b))
                .toList();
    }

    private static Optional<Map<String, String>> needs(String manager, String position,
            LeagueProfile after, LeagueProfile was) {
        Optional<PositionProfile> now = profileOf(after, manager).flatMap(team -> team.at(position));
        Optional<PositionProfile> then = profileOf(was, manager).flatMap(team -> team.at(position));
        if (now.isEmpty() || then.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("team", manager);
        facts.put("position", position);
        facts.put("startersBefore", Ordinal.standing(then.get().starterRank(),
                then.get().teams()));
        facts.put("startersAfter", Ordinal.standing(now.get().starterRank(),
                now.get().teams()));
        facts.put("rankMeaning", "1st is the league's best %s starters, by points a game "
                .formatted(position) + "the rest of the season");
        facts.put("population", "the %d teams in the league".formatted(now.get().teams()));
        return Optional.of(facts);
    }

    private Map<String, String> playerFacts(LeagueWeek league, LeagueTrade trade,
            LeagueTrade.Player player, List<Starting> starting, Map<String, Double> perGame) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("player", player.name());
        facts.put("position", player.position());
        trade.sender(player).ifPresent(from -> facts.put("from", from));
        String to = trade.moves().stream().filter(move -> move.piece().equals(player))
                .map(LeagueTrade.Move::to).findFirst().orElse("");
        facts.put("to", to);
        Optional.ofNullable(perGame.get(player.playerId())).ifPresent(points -> facts.put(
                "pointsPerGame", "%s points a game the rest of the season".formatted(
                        String.format(Locale.ROOT, "%.1f", points))));
        starting.stream().filter(start -> start.player().equals(player)).findFirst()
                .ifPresentOrElse(start -> {
                    facts.put("lineup", "starts for %s".formatted(to));
                    if (!start.aheadOf().isEmpty()) {
                        facts.put("aheadOf", "moves ahead of %s at %s".formatted(
                                Prose.listed(start.aheadOf().stream()
                                        .map(RatedPlayer::name).toList()), player.position()));
                    }
                }, () -> facts.put("lineup", "would sit on %s's bench".formatted(to)));
        league.rosters().stream()
                .map(roster -> roster.playerHealth().get(player.playerId()))
                .filter(health -> health != null && health != PlayerHealth.ACTIVE)
                .findFirst()
                .ifPresent(health -> facts.put("status", health.name()));
        Map<String, String> news = research.factsFor(player.playerId());
        Stream.of("latestReport", "latestReportSource").filter(news::containsKey)
                .forEach(key -> facts.put(key, news.get(key)));
        return facts;
    }

    /**
     * Prices the rest of the season for every rostered player, as the
     * rosters stand after the trade and stood before it.
     */
    private SourceResult<RestOfSeason> price(LeagueWeek after, LeagueWeek before) {
        Map<String, String> positions = new HashMap<>();
        Map<String, String> teams = new HashMap<>();
        Stream.concat(after.rosters().stream(), before.rosters().stream()).forEach(roster -> {
            positions.putAll(roster.playerPositions());
            teams.putAll(roster.playerTeams());
        });
        return projections.restOfSeason(after, positions, teams);
    }

    /**
     * Returns the league as it stood before the trade: every player it
     * moved put back on the roster that sent him. Picks change no lineup,
     * so they stay where they are.
     */
    static LeagueWeek before(LeagueWeek league, LeagueTrade trade) {
        Map<String, RosterSnapshot> byManager = new HashMap<>();
        league.rosters().forEach(roster -> byManager.put(roster.manager(), roster));
        List<RosterSnapshot> rosters = league.rosters().stream()
                .map(roster -> reverted(roster, trade, byManager))
                .toList();
        Snapshot snapshot = league.snapshot();
        return new LeagueWeek(league.league(),
                new Snapshot(snapshot.at(), snapshot.leagueStatus(), rosters), league.week());
    }

    private static RosterSnapshot reverted(RosterSnapshot roster, LeagueTrade trade,
            Map<String, RosterSnapshot> byManager) {
        Set<String> leaving = new LinkedHashSet<>();
        List<String> returning = new ArrayList<>();
        Map<String, PlayerHealth> health = new HashMap<>(roster.playerHealth());
        Map<String, String> names = new HashMap<>(roster.playerNames());
        Map<String, String> positions = new HashMap<>(roster.playerPositions());
        Map<String, String> teams = new HashMap<>(roster.playerTeams());
        for (LeagueTrade.Move move : trade.moves()) {
            if (!(move.piece() instanceof LeagueTrade.Player player)) {
                continue;
            }
            String id = player.playerId();
            if (move.to().equals(roster.manager())) {
                leaving.add(id);
            }
            RosterSnapshot holder = byManager.get(move.to());
            if (move.from().equals(roster.manager()) && holder != null) {
                returning.add(id);
                copy(holder.playerHealth(), health, id);
                copy(holder.playerNames(), names, id);
                copy(holder.playerPositions(), positions, id);
                copy(holder.playerTeams(), teams, id);
            }
        }
        if (leaving.isEmpty() && returning.isEmpty()) {
            return roster;
        }
        List<String> players = new ArrayList<>(roster.players().stream()
                .filter(id -> !leaving.contains(id)).toList());
        returning.stream().filter(id -> !players.contains(id)).forEach(players::add);
        return new RosterSnapshot(roster.rosterId(), roster.ownerId(), roster.ownerName(),
                roster.userRoster(), without(roster.starters(), leaving), players,
                without(roster.reserve(), leaving), without(roster.taxi(), leaving), health,
                names, positions, teams, roster.teamRecord(), roster.waiverBudgetUsed());
    }

    private static <V> void copy(Map<String, V> from, Map<String, V> to, String id) {
        Optional.ofNullable(from.get(id)).ifPresent(value -> to.put(id, value));
    }

    private static List<String> without(List<String> ids, Set<String> leaving) {
        return ids.stream().filter(id -> !leaving.contains(id)).toList();
    }

    private static EvidenceItem item(String id, Instant now, Map<String, String> facts) {
        return new EvidenceItem(id, SOURCE, Optional.empty(), now,
                "a trade in the user's league, read against each team's roster", facts);
    }
}
