package otto.alerts;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import otto.advice.BundlePlayer;
import otto.advice.EvidenceBundle;
import otto.advice.EvidenceItem;
import otto.advice.LineupMove;
import otto.advice.RosterPlan;
import otto.analytics.PlayerAnalytics;
import otto.check.WeekFacts;
import otto.decisions.RosterPlans;
import otto.directory.PlayerHealth;
import otto.format.TelegramHtml;
import otto.lineup.Slot;
import otto.snapshot.RosterSnapshot;

final class LineupEvidence {

    static final int PREGAME_MAX_LENGTH = 280;
    static final int MAX_LENGTH = 600;

    /**
     * The longest advice on a Questionable or Doubtful player: what his
     * news says about his chance to play and a reminder to check before
     * kickoff, in two or three short lines.
     */
    static final int UNCERTAIN_MAX_LENGTH = 280;

    private static final int MINUTE_ROUNDING = 5;
    private static final String EMPTY_STARTER = "0";

    record Draft(EvidenceBundle bundle, Optional<String> urgentFacts, boolean holdStaysSilent,
            Map<String, String> candidateReasons) {

        /**
         * Adds the newest injury, availability or roster report the
         * pre-send read found, when it found one. The read time and any
         * read failure stay out: they change on every Check and are not
         * facts about the player.
         */
        Draft withNews(String playerId, Map<String, String> research, Instant readAt) {
            String report = research.get("latestReport");
            if (playerId == null || report == null) {
                return this;
            }
            Map<String, String> facts = new LinkedHashMap<>();
            facts.put("latestReport", report);
            facts.put("latestReportSource", research.getOrDefault("latestReportSource", "unknown"));
            facts.put("reportSources", research.getOrDefault("reportSources", "unknown"));
            List<EvidenceItem> evidence = new ArrayList<>(bundle.evidence());
            evidence.add(new EvidenceItem("news-" + playerId, "sleeper:news",
                    Optional.ofNullable(research.get("latestReportPublished")).map(Instant::parse),
                    readAt, "latest injury, availability or roster report", facts));
            return new Draft(new EvidenceBundle(bundle.task(), evidence, bundle.players(),
                    bundle.legalMoves(), bundle.noChangeAllowed(), bundle.kickoffPhrase(),
                    bundle.maxLength(), bundle.budget(), bundle.rosterPlans(),
                    bundle.unknowns()), urgentFacts, holdStaysSilent,
                    candidateReasons);
        }
    }

    private final RosterSnapshot roster;
    private final WeekFacts week;
    private final Instant rosterReadAt;
    private final Instant now;
    private final PlayerAnalytics.Week analytics;
    private final List<EvidenceItem> evidence = new ArrayList<>();
    private final Map<String, BundlePlayer> players = new LinkedHashMap<>();
    private final Map<String, String> reasons = new LinkedHashMap<>();

    LineupEvidence(RosterSnapshot roster, WeekFacts week, Instant rosterReadAt,
            Instant now, PlayerAnalytics.Week analytics) {
        this.roster = roster;
        this.week = week;
        this.rosterReadAt = rosterReadAt;
        this.now = now;
        this.analytics = analytics;
    }

    static Draft edge(AlertCandidate candidate, RosterSnapshot roster, WeekFacts week,
            Instant rosterReadAt, Instant now, Instant kickoff, PlayerAnalytics.Week analytics) {
        LineupEvidence builder = new LineupEvidence(roster, week, rosterReadAt, now, analytics);
        Map<String, String> facts = candidate.facts();
        String bench = facts.get("benchId");
        String starter = facts.get(BenchEdgeDetector.STARTER_ID);
        builder.addPlayer(bench, "bench player who out-projects a starter");
        builder.addPlayer(starter, "starter the bench player out-projects");
        Map<String, String> problem = new LinkedHashMap<>();
        problem.put("problem", "a bench player out-projects a starter");
        problem.put("slot", facts.get("slot"));
        problem.put("projectedEdge", facts.get("edge"));
        builder.addProblem(problem);
        return builder.draft("Advise whether to make this bench-for-starter swap.",
                List.of(new LineupMove(bench, starter, facts.get("slot"))), true,
                kickoff, Optional.empty(), true);
    }

    static Draft legality(AlertCandidate candidate, RosterSnapshot roster, WeekFacts week,
            Instant rosterReadAt, Instant now, Instant kickoff, PlayerAnalytics.Week analytics) {
        LineupEvidence builder = new LineupEvidence(roster, week, rosterReadAt, now, analytics);
        int slotIndex = Integer.parseInt(candidate.facts().get(LineupLegalityDetector.SLOT_INDEX));
        Slot slot = week.startingSlots().get(slotIndex);
        String playerId = candidate.playerId();
        if (playerId != null) {
            builder.addPlayer(playerId, "starter who cannot score this week");
        }
        Map<String, String> problem = new LinkedHashMap<>();
        problem.put("problem", problemWithoutLockWording(candidate.facts().get("reason")));
        problem.put("slot", slot.name());
        builder.addProblem(problem);
        List<LineupMove> moves = builder.legalStarts(slotIndex);
        String why = playerId == null
                ? "it is empty"
                : PlayerHealth.valueOf(candidate.facts().getOrDefault("playerHealth",
                                PlayerHealth.ACTIVE.name())).rulesOutPlaying()
                        ? "%s is %s".formatted(TelegramHtml.escape(builder.name(playerId)),
                                builder.designation(playerId))
                        : "%s is on bye".formatted(TelegramHtml.escape(builder.name(playerId)));
        String fact = fillSlot(slot) + ": " + why + ".";
        return builder.draft("Advise how to fill this starting slot, which scores zero as set.",
                moves, moves.isEmpty(), kickoff, Optional.of(fact), false);
    }

    static Draft impaired(String playerId, RosterSnapshot roster, WeekFacts week,
            Instant rosterReadAt, Instant now, Instant kickoff, PlayerAnalytics.Week analytics) {
        LineupEvidence builder = new LineupEvidence(roster, week, rosterReadAt, now, analytics);
        int slotIndex = roster.starters().indexOf(playerId);
        Slot slot = week.startingSlots().get(slotIndex);
        builder.addPlayer(playerId, "starter with an uncertain designation");
        Map<String, String> problem = new LinkedHashMap<>();
        problem.put("problem", "a starter has an uncertain designation as his game nears");
        problem.put("slot", slot.name());
        builder.addProblem(problem);
        String fact = "%s in your %s slot.".formatted(TelegramHtml.bold("%s is still %s"
                .formatted(builder.name(playerId), builder.designation(playerId))), slot.label());
        return builder.draft("Advise whether to keep this starter in or replace him.",
                builder.legalStarts(slotIndex), true, kickoff, Optional.of(fact),
                false);
    }

    private Draft draft(String task, List<LineupMove> moves, boolean noChangeAllowed,
            Instant kickoff, Optional<String> fact, boolean holdStaysSilent) {
        Optional<String> kickoffPhrase = Optional.ofNullable(kickoff).map(this::kickoffPhrase);
        EvidenceBundle bundle = new EvidenceBundle(task, evidence, List.copyOf(players.values()),
                moves, noChangeAllowed, kickoffPhrase,
                kickoffPhrase.isPresent() ? PREGAME_MAX_LENGTH : MAX_LENGTH, Optional.empty(),
                List.of(), List.of());
        Optional<String> urgentFacts = fact.map(text -> text + "\n" + bestOption(moves));
        return new Draft(bundle, urgentFacts, holdStaysSilent, Map.copyOf(reasons));
    }

    /**
     * @param urgentFacts the verified text sent when the advice cannot
     *        be had, empty when nothing is sent then
     * @param holdStaysSilent true when advice to hold with no lineup
     *        change is not worth sending unasked
     */
    Draft decisionDraft(String task, List<LineupMove> moves, boolean noChangeAllowed,
            List<RosterPlan> plans, List<String> unknowns, Optional<String> urgentFacts,
            boolean holdStaysSilent) {
        return decisionDraft(task, moves, noChangeAllowed, plans, unknowns, urgentFacts,
                holdStaysSilent, MAX_LENGTH);
    }

    /**
     * As {@link #decisionDraft(String, List, boolean, List, List, Optional, boolean)}, with
     * the longest message allowed, in characters.
     */
    Draft decisionDraft(String task, List<LineupMove> moves, boolean noChangeAllowed,
            List<RosterPlan> plans, List<String> unknowns, Optional<String> urgentFacts,
            boolean holdStaysSilent, int maxLength) {
        EvidenceBundle bundle = new EvidenceBundle(task, evidence, List.copyOf(players.values()),
                moves, noChangeAllowed, Optional.empty(), maxLength, Optional.empty(), plans,
                unknowns);
        return new Draft(bundle, urgentFacts, holdStaysSilent, Map.copyOf(reasons));
    }

    void addItem(EvidenceItem item) {
        evidence.add(item);
    }

    void addPlayer(String playerId, String fullName, String reason, Map<String, String> facts,
            Optional<String> projection) {
        if (players.containsKey(playerId)) {
            return;
        }
        players.put(playerId, new BundlePlayer(playerId, fullName, projection));
        reasons.put(playerId, reason);
        evidence.add(new EvidenceItem("player-" + playerId, "sleeper:players", Optional.empty(),
                rosterReadAt, "who he is and his injury designation", facts));
        evidence.add(new EvidenceItem("projection-" + playerId, "sleeper:projections",
                Optional.empty(), now, "projected points this week in league scoring",
                Map.of("projectedPoints", projection.orElse("no projection available"))));
    }

    List<LineupMove> legalStarts(int slotIndex) {
        Slot slot = week.startingSlots().get(slotIndex);
        String occupant = slotIndex < roster.starters().size()
                ? roster.starters().get(slotIndex) : EMPTY_STARTER;
        String bench = occupant == null || EMPTY_STARTER.equals(occupant) ? null : occupant;
        Set<String> starters = new HashSet<>(roster.starters());
        List<LineupMove> moves = new ArrayList<>();
        roster.players().stream()
                .filter(playerId -> !starters.contains(playerId))
                .filter(playerId -> !roster.reserve().contains(playerId))
                .filter(playerId -> !roster.taxi().contains(playerId))
                .filter(playerId -> week.fits(roster, playerId, slot))
                .filter(playerId -> week.canPlay(roster, playerId))
                .filter(playerId -> week.games()
                        .map(games -> !games.locked(roster.playerTeams().get(playerId), now))
                        .orElse(true))
                .sorted(Comparator.comparingDouble(this::points).reversed()
                        .thenComparing(Comparator.naturalOrder()))
                .forEach(playerId -> {
                    addPlayer(playerId, "playable bench option for the %s slot"
                            .formatted(slot.label()), !moves.isEmpty());
                    moves.add(new LineupMove(playerId, bench, slot.name()));
                });
        return moves;
    }

    /**
     * Returns the fallback's line on the slot's best playable bench
     * option and his projection, the first of {@code moves}.
     */
    String bestOption(List<LineupMove> moves) {
        if (moves.isEmpty()) {
            return "No playable bench player fits it.";
        }
        String best = moves.getFirst().start();
        return "Best bench option: %s (%s)".formatted(TelegramHtml.escape(name(best)),
                projection(best).map(points -> "Proj " + points).orElse("no projection"));
    }

    static String fillSlot(Slot slot) {
        return TelegramHtml.bold("Fill your %s slot".formatted(slot.label()));
    }

    void addPlayer(String playerId, String reason) {
        addPlayer(playerId, reason, false);
    }

    /**
     * Adds a player's roster and projection items and what
     * {@link PlayerAnalytics} holds about him.
     *
     * @param brief true for one option among many, such as a bench player
     *        behind the best option for a slot; he gets the short form of his
     *        analytics, so an alert with many options stays small
     */
    private void addPlayer(String playerId, String reason, boolean brief) {
        if (players.containsKey(playerId)) {
            return;
        }
        Optional<String> projection = projection(playerId);
        players.put(playerId, new BundlePlayer(playerId, name(playerId), projection));
        reasons.put(playerId, reason);

        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("fullName", name(playerId));
        facts.put("position", week.positionOf(roster, playerId).orElse("unknown"));
        facts.put("nflTeam", roster.playerTeams().getOrDefault(playerId, "unknown"));
        facts.put("designation", designation(playerId));
        facts.put("lineupRole", lineupRole(playerId));
        week.games().map(games -> games.onBye(roster.playerTeams().get(playerId)))
                .filter(Boolean::booleanValue)
                .ifPresent(bye -> facts.put("schedule", "on bye this week"));
        evidence.add(new EvidenceItem("player-" + playerId, "sleeper:roster-and-players",
                Optional.empty(), rosterReadAt, "roster role and injury designation", facts));
        evidence.add(new EvidenceItem("projection-" + playerId, "sleeper:projections",
                Optional.empty(), now, "projected points this week in league scoring",
                Map.of("projectedPoints", projection.orElse("no projection available"))));
        String position = week.positionOf(roster, playerId).orElse(null);
        String team = roster.playerTeams().get(playerId);
        if (brief) {
            evidence.addAll(analytics.briefEvidenceAbout(playerId, name(playerId), position,
                    team));
        } else {
            addAnalytics(playerId, name(playerId), position, team);
        }
    }

    void addAnalytics(String playerId, String fullName, String position, String team) {
        evidence.addAll(analytics.evidenceAbout(playerId, fullName, position, team));
    }

    static String problemWithoutLockWording(String reason) {
        return switch (reason) {
            case "empty slot" -> "a starting slot is empty";
            case "bye starter" -> "a starter is on bye this week";
            default -> "a starter is ruled out";
        };
    }

    void addProblem(Map<String, String> facts) {
        week.weekNumber().ifPresent(number -> facts.put("week", String.valueOf(number)));
        evidence.add(new EvidenceItem("problem", "otto:lineup-check", Optional.empty(), now,
                "the lineup problem Otto computed", facts));
    }

    private String lineupRole(String playerId) {
        int index = roster.starters().indexOf(playerId);
        if (index >= 0 && index < week.startingSlots().size()) {
            return "starting in the %s slot".formatted(week.startingSlots().get(index).label());
        }
        if (roster.reserve().contains(playerId)) {
            return "on IR";
        }
        return roster.taxi().contains(playerId) ? "on the taxi squad" : "on the bench";
    }

    private String kickoffPhrase(Instant kickoff) {
        long minutes = Math.max(0, Duration.between(now, kickoff).toMinutes());
        long rounded = Math.max(MINUTE_ROUNDING,
                Math.round(minutes / (double) MINUTE_ROUNDING) * MINUTE_ROUNDING);
        return "game starts in roughly %d minutes".formatted(rounded);
    }

    private Optional<String> projection(String playerId) {
        return week.projections()
                .flatMap(table -> table.points(playerId,
                        week.positionOf(roster, playerId).orElse(null)))
                .map(points -> String.format(Locale.ROOT, "%.1f", points));
    }

    private double points(String playerId) {
        return projection(playerId).map(Double::parseDouble).orElse(Double.NEGATIVE_INFINITY);
    }

    String name(String playerId) {
        return roster.playerNames().getOrDefault(playerId, playerId);
    }

    private String designation(String playerId) {
        return RosterPlans.designation(
                roster.playerHealth().getOrDefault(playerId, PlayerHealth.ACTIVE));
    }
}
