package otto.board;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

import otto.advice.AdviceAnswer;
import otto.advice.AdviceCheck;
import otto.advice.AdviceForm;
import otto.advice.AdvicePrompt;
import otto.advice.AdviceRule;
import otto.advice.CheckFailure;
import otto.advice.Citations;
import otto.advice.EvidenceBundle;
import otto.advice.FriendVoice;
import otto.advice.NamedIds;
import otto.advice.RankConvention;
import otto.directory.DirectoryPlayer;
import otto.storage.OttoJson;

/**
 * The waiver board as a form of advice: the instructions the model
 * ranks the candidates under, and the checks its board must pass. The
 * board's text goes through every {@link AdviceCheck} rule, and the
 * board itself must recommend only screened free agents, each once,
 * with no score, no "Cons:" list and nothing longer than an entry may
 * be. When the user asked to focus the round on some positions, every
 * entry outside them must say why it beats them, and no other entry may.
 * Its bids and drops must pass {@link BidCheck}.
 *
 * <p>Slips that change no fact are put right when the reply is read,
 * not failed: a player written by exact full name where an id belongs,
 * bracketed lists of evidence ids in the text, moves listed under
 * "optional" on a board that does not hold, and an "outsideFocus" in a
 * round with no focus. The checks then run in one pass, so the one
 * correction attempt is handed every failure at once; only the text
 * checks wait when an entry names a player who is not a candidate,
 * since his entry cannot be laid out.
 */
final class BoardForm implements AdviceForm<BoardAnswer> {

    static final String INSTRUCTIONS = FriendVoice.PERSONA + """
            You are writing to the user about this week's waiver claims.

            The user message is an evidence bundle as JSON. State facts only from the
            evidence bundle: never from memory, never invented. Every number you write
            must appear in the evidence. Name only players listed in "players". Recommend
            only the free agents that have a "candidate-<playerId>" evidence item.
            """ + RankConvention.ADVICE_RULES + """

            Weigh each candidate's role and opportunity first: snaps, targets, carries
            and their shares, air yards, red-zone, end-zone and first-read work, and
            expected points. A matchup, such as the opponent's rank against his position
            or the rest of his schedule, adds to a role and never replaces one. Read a
            quiet box score against how much he was used.
            Treat falling usage as a warning even after good production. Let a verified
            role change outweigh a lagging projection. One strong game can justify a
            pickup, but never call it a breakout. A value written as unknown is not
            zero. Last season's numbers are early-season context only. Trending adds
            are attention, never a reason on their own. A candidate whose evidence says
            "trending, but this week's usage numbers aren't in yet" is on the board only
            because many users are adding him: never present it as usage, role or
            production, and say his usage this week is not known yet. Weigh every
            candidate against the roster needs and the user's roster: an empty slot
            first, then weak slots, and a large upgrade anywhere can beat a small patch.
            """ + AdvicePrompt.DECIDING_FACTS + """

            Rank only players worth a claim, best first, and never pad the list. When
            no pickup improves the roster, set "hold" to true, open by telling the user
            to hold and save FAAB, and list any reasonable speculative moves under
            "optional". Otherwise "optional" is empty.

            Write the opening in one or two short sentences, and each reasoning in two
            or three short sentences, at most 700 characters each, that tell the user
            why the player is worth a claim: what he has been doing lately, what changed
            for him, and what he fixes on the user's roster. Give each player his own
            reason; no two should follow the same sentence pattern. The bid, range and drop are shown on their own lines above the
            reasoning, so the reasoning need not repeat them.
            Introduce every player by full name before using a surname alone. Never
            write a score, a confidence label such as High or Medium, or a "Cons:"
            list; when something is uncertain, say exactly what is uncertain. Never say
            a player "locks".

            """ + FriendVoice.RULE + """

            Bids follow the "faab" evidence. When it says bids are allowed, give every
            entry a "bid" in whole dollars with low <= target <= high, inside its
            minimum bid and highest legal bid. You choose the range and the target, from
            the player's ceiling, how long his value lasts, scarcity at his position, the
            user's lineup gain and the cost of the drop: a one-week patch costs less than
            a lasting upgrade. Read the league's own bidding in "competition" first,
            including the claims that lost, and every rival's budget left; use the
            published consensus only as a cross-check behind it. In "limit", say in one
            sentence why the high is where the user should stop. You may go to most or
            all of the budget in an exceptional or late-season case; then say what it
            costs the user. When bids are withheld or the league claims by priority, leave
            out "bid", leave "limit" empty and state no dollar amount anywhere.

            When the user's roster has no open spot, put in "drop" the playerId, from
            "players", of the rostered player each claim replaces: his id, never his
            name. When the evidence has a "drops" item, drop only from the bottom of
            it: one of its "leastValuable" players, or the least valuable rostered
            player at the pickup's own position. Each one's value is in his own
            "drop-value-<playerId>" item. List in "together" the picks meant to
            land together:
            they must drop different players and stay affordable together at the top of
            their ranges. Every pick not in "together" is an alternative for the same
            roster spot.

            When the evidence has a "preference" item, the user asked for this claim
            round's board in their own words, quoted there. For a focus, rank the best
            players at the focused positions first, but still rank a player at another
            position when he is clearly the better pickup, and give each such player an
            "outsideFocus" of one or two sentences on why he beats the options at the
            focused positions. Leave "outsideFocus" empty for every other entry.

            Answer with only this JSON object:
            {
              "hold": false,
              "opening": "the board's first paragraph",
              "picks": [{"playerId": "<candidate playerId>", "reasoning": "<why>",
                         "outsideFocus": "",
                         "bid": {"low": 7, "target": 9, "high": 12},
                         "limit": "<why the high is where to stop>",
                         "drop": "<rostered playerId, or null for an open spot>"}],
              "optional": [<entries shaped like picks>],
              "together": ["<playerId of a pick>"],
              "claims": [{"text": "<one factual statement>", "evidence": ["<evidence id>"]}]
            }
            """ + Citations.RULE;

    /**
     * A board as it is checked and sent.
     *
     * @param cited the evidence ids the citation lists taken out of its
     *        text named
     */
    private record Read(BoardAnswer answer, Set<String> cited) {
    }

    private static final Pattern CODE_FENCE =
            Pattern.compile("(?s)^```(?:json)?\\s*(.*?)\\s*```$");

    /**
     * A candidate's 0 to 100 board score written out, such as "a score
     * of 82", "scores 82" or "82/100". What a player scored on the field
     * is a stat: "scored 10.0 points", "scored 2 rushing touchdowns",
     * "scored 12.4 in week 3".
     */
    private static final Pattern SCORE = Pattern.compile(
            "(?i)\\bscore\\s+of\\s+\\d"
                    + "|\\bscore[sd]\\s+\\d+(?:\\.\\d+)?(?![\\d.]*\\d)"
                    + "(?!\\s+(?:[\\w-]+\\s+){0,2}(?:points?|pts|touchdowns?|TDs?|times)\\b"
                    + "|\\s+in\\s+week\\b)"
                    + "|\\b\\d+\\s*(?:/|out of)\\s*100\\b");
    private static final Pattern CONS = Pattern.compile("(?i)\\bcons\\s*:");

    private final AdviceCheck check;
    private final Map<String, DirectoryPlayer> candidates;
    private final Set<String> focus;
    private final BidCheck bids;

    /**
     * @param candidates the screened pool, the only players the board may recommend
     * @param focus the positions the user asked this round to focus on;
     *        empty when he asked for no focus
     */
    BoardForm(AdviceCheck check, Map<String, DirectoryPlayer> candidates, Set<String> focus,
            BidCheck bids) {
        this.check = check;
        this.candidates = Map.copyOf(candidates);
        this.focus = Set.copyOf(focus);
        this.bids = bids;
    }

    @Override
    public String name() {
        return "waiver-board";
    }

    @Override
    public String instructions() {
        return INSTRUCTIONS;
    }

    @Override
    public AdviceCheck.Verdict<BoardAnswer> check(EvidenceBundle bundle, String reply) {
        Optional<BoardAnswer> parsed = parse(reply);
        if (parsed.isEmpty()) {
            return AdviceCheck.Verdict.unreadable("The answer is not the JSON object the "
                    + "instructions ask for, with a non-empty \"opening\".");
        }
        Read read = read(bundle, parsed.get());
        BoardAnswer answer = read.answer();
        List<CheckFailure> failures = new ArrayList<>(checkShape(answer));
        failures.addAll(bids.check(answer));
        List<String> named = answer.entries().stream().map(BoardAnswer.Entry::playerId).toList();
        if (candidates.keySet().containsAll(named)) {
            String text = BoardMessage.checkedText(answer, candidates);
            failures.addAll(check.checkAnswer(bundle, new AdviceAnswer(text, Optional.empty(),
                    named, answer.claims(), List.of(), Optional.empty(), List.of()),
                    read.cited()));
            if (SCORE.matcher(text).find()) {
                failures.add(AdviceRule.VOICE.broken(
                        "Never write a score; give the reasons instead."));
            }
            if (CONS.matcher(text).find()) {
                failures.add(AdviceRule.VOICE.broken(
                        "Never write a \"Cons:\" list; say what could change the call."));
            }
        }
        return AdviceCheck.Verdict.checked(answer, failures);
    }

    /**
     * Returns the board with its harmless slips put right: names read as
     * ids, citation lists out of every text, "optional" emptied unless
     * the board holds, and "outsideFocus" emptied when the round has no
     * focus.
     */
    private Read read(EvidenceBundle bundle, BoardAnswer answer) {
        Set<String> cited = new LinkedHashSet<>();
        UnaryOperator<String> prose = text -> {
            Citations.Stripped stripped = Citations.strip(text, bundle);
            cited.addAll(stripped.cited());
            return stripped.text();
        };
        Map<String, String> names = new LinkedHashMap<>();
        candidates.forEach((playerId, player) -> names.put(playerId, player.fullName()));
        UnaryOperator<BoardAnswer.Entry> entry = written -> new BoardAnswer.Entry(
                NamedIds.resolve(written.playerId(), names), prose.apply(written.reasoning()),
                focus.isEmpty() ? "" : prose.apply(written.outsideFocus()), written.bid(),
                prose.apply(written.limit()), written.drop().map(bids::rostered));
        BoardAnswer read = new BoardAnswer(answer.hold(), prose.apply(answer.opening()),
                answer.picks().stream().map(entry).toList(),
                answer.hold() ? answer.optional().stream().map(entry).toList() : List.of(),
                answer.together().stream().map(id -> NamedIds.resolve(id, names)).toList(),
                Citations.strip(answer.claims(), bundle));
        return new Read(read, cited);
    }

    private List<CheckFailure> checkShape(BoardAnswer answer) {
        List<CheckFailure> failures = new ArrayList<>();
        if (answer.hold() && !answer.picks().isEmpty()) {
            failures.add(AdviceRule.LAYOUT.broken(
                    "A holding board recommends no claim: move the picks to \"optional\" "
                            + "or set \"hold\" to false."));
        }
        if (!answer.hold() && answer.picks().isEmpty()) {
            failures.add(AdviceRule.LAYOUT.broken(
                    "A board that does not hold must recommend at least one pick."));
        }
        if (answer.opening().length() > WaiverEvidence.PART_MAX_LENGTH) {
            failures.add(AdviceRule.LENGTH.broken("The opening is %d characters; the limit is %d."
                    .formatted(answer.opening().length(), WaiverEvidence.PART_MAX_LENGTH)));
        }
        Set<String> seen = new HashSet<>();
        for (BoardAnswer.Entry entry : concat(answer.picks(), answer.optional())) {
            if (!candidates.containsKey(entry.playerId())) {
                failures.add(AdviceRule.PLAYERS.broken(
                        "Player id %s is not a free agent on this board; recommend only "
                                .formatted(entry.playerId()) + "the candidates."));
            } else if (!seen.add(entry.playerId())) {
                failures.add(AdviceRule.LAYOUT.broken("%s appears on the board more than once."
                        .formatted(candidates.get(entry.playerId()).fullName())));
            }
            failures.addAll(AdviceRule.FOCUS.broken(checkFocus(entry)));
            if (entry.reasoning().isBlank()) {
                failures.add(AdviceRule.LAYOUT.broken("Every entry needs its reasoning."));
            } else if (entry.reasoning().length() > WaiverEvidence.PART_MAX_LENGTH) {
                failures.add(AdviceRule.LENGTH.broken(
                        "The reasoning for player id %s is %d characters; the limit is %d."
                                .formatted(entry.playerId(), entry.reasoning().length(),
                                        WaiverEvidence.PART_MAX_LENGTH)));
            }
        }
        candidates.values().stream()
                .filter(player -> !seen.contains(player.playerId()))
                .filter(player -> answer.opening().contains(player.fullName()))
                .forEach(player -> failures.add(AdviceRule.PLAYERS.broken(
                        ("The opening names %s, a free agent the "
                                + "board never lists: list him under \"picks\" or leave him out of "
                                + "the opening.").formatted(player.fullName()))));
        return failures;
    }

    private List<String> checkFocus(BoardAnswer.Entry entry) {
        DirectoryPlayer player = candidates.get(entry.playerId());
        if (player == null) {
            return List.of();
        }
        if (focus.isEmpty()) {
            return List.of();
        }
        boolean explained = !entry.outsideFocus().isBlank();
        boolean outside = !focus.contains(player.position());
        if (outside && !explained) {
            return List.of("%s is outside the focus on %s: say in \"outsideFocus\" why he "
                    .formatted(player.fullName(), String.join(" and ", new TreeSet<>(focus)))
                    + "beats the options there, or leave him off.");
        }
        if (!outside && explained) {
            return List.of("%s plays a focused position: leave his \"outsideFocus\" empty."
                    .formatted(player.fullName()));
        }
        if (entry.outsideFocus().length() > WaiverEvidence.PART_MAX_LENGTH) {
            return List.of("The \"outsideFocus\" for %s is %d characters; the limit is %d."
                    .formatted(player.fullName(), entry.outsideFocus().length(),
                            WaiverEvidence.PART_MAX_LENGTH));
        }
        return List.of();
    }

    private static List<BoardAnswer.Entry> concat(List<BoardAnswer.Entry> first,
            List<BoardAnswer.Entry> second) {
        List<BoardAnswer.Entry> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    static Optional<BoardAnswer> parse(String reply) {
        String text = reply.strip();
        Matcher fence = CODE_FENCE.matcher(text);
        if (fence.matches()) {
            text = fence.group(1);
        }
        JsonNode root;
        try {
            root = OttoJson.MAPPER.readTree(text);
        } catch (IOException e) {
            return Optional.empty();
        }
        if (!root.isObject() || !root.path("opening").isTextual()
                || root.path("opening").asText().isBlank()) {
            return Optional.empty();
        }
        List<AdviceAnswer.Claim> claims = new ArrayList<>();
        root.path("claims").forEach(claim -> {
            List<String> evidence = new ArrayList<>();
            claim.path("evidence").forEach(id -> evidence.add(id.asText()));
            claims.add(new AdviceAnswer.Claim(claim.path("text").asText(""), evidence));
        });
        List<String> together = new ArrayList<>();
        root.path("together").forEach(id -> together.add(id.asText()));
        return Optional.of(new BoardAnswer(root.path("hold").asBoolean(false),
                root.path("opening").asText(), entries(root.path("picks")),
                entries(root.path("optional")), together, claims));
    }

    private static List<BoardAnswer.Entry> entries(JsonNode array) {
        List<BoardAnswer.Entry> entries = new ArrayList<>();
        array.forEach(entry -> entries.add(new BoardAnswer.Entry(
                entry.path("playerId").asText(""), entry.path("reasoning").asText(""),
                entry.path("outsideFocus").asText(""), bid(entry.path("bid")),
                entry.path("limit").asText(""),
                Optional.of(entry.path("drop"))
                        .filter(drop -> drop.isTextual() && !drop.asText().isBlank())
                        .map(JsonNode::asText))));
        return entries;
    }

    private static Optional<BoardAnswer.Bid> bid(JsonNode bid) {
        if (!bid.path("low").isNumber() || !bid.path("target").isNumber()
                || !bid.path("high").isNumber()) {
            return Optional.empty();
        }
        return Optional.of(new BoardAnswer.Bid(bid.path("low").asDouble(),
                bid.path("target").asDouble(), bid.path("high").asDouble()));
    }
}
