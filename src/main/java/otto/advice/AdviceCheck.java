package otto.advice;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectoryStore;
import otto.format.TelegramHtml;
import otto.storage.OttoJson;

/**
 * Holds a model-written answer to its evidence bundle before anything is sent.
 * It checks player identities and names, every number, every rank written as an
 * ordinal such as "3rd", every comparison, the recommended move against the
 * legal moves, any dollar amount against the verified budget, the chosen roster
 * plan against the legal plans and the players it moves, that the advice is
 * conditional on every unknown, that every claim cites evidence that supports
 * it, and the message's voice: no "lock", no confidence labels, no evidence id
 * written out, the kickoff phrase when one is required, the length limit,
 * matchups written in words with every defense rank dotted
 * ({@link MatchupWording}), figures below expected said to be below
 * ({@link SignWording}), and estimated figures called estimates
 * ({@link EstimateWording}).
 *
 * <p>It reads the words the user sees: the message with its formatting tags and
 * emoji removed, so bold or a coloured dot never fails a check and never counts
 * toward the length.
 *
 * <p>Some things a model writes are read for what they mean instead of failed.
 * A player written by exact full name where an id belongs is read as that
 * player ({@link NamedIds}). A bracketed list of evidence ids in the text is
 * taken out as the citation it is ({@link Citations}). A week the evidence
 * covers, as in "in Week 10", is a label and not a stated number
 * ({@link WeekMentions}).
 *
 * <p>Each failure is written for the model to read, because the correction
 * attempt hands the failures back to it.
 */
@Component
public class AdviceCheck {

    private static final Pattern LOCK = Pattern.compile("(?i)\\block(s|ed|ing)?\\b");
    private static final Pattern CONFIDENCE_LABEL =
            Pattern.compile("(?i:\\bconfidence\\b)|\\b(HIGH|MEDIUM|LOW)\\b");
    private static final Pattern DOLLARS = Pattern.compile("\\$\\s?(\\d+)");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern CODE_FENCE = Pattern.compile("(?s)^```(?:json)?\\s*(.*?)\\s*```$");
    private static final String PROJECTION = "projection";
    private static final String MATCHUP_PREFIX = "matchup-";

    /**
     * Surnames that are also everyday English words. One of them opening
     * a sentence reads as the word, as in "Love the matchup", so only its
     * other uses count as a surname mention.
     */
    private static final Set<String> COMMON_WORD_SURNAMES = Set.of(
            "One", "Two", "Three", "Four", "Five", "Six", "Love", "Hill", "Will", "Hope",
            "Long", "Little", "Young", "Strong", "Swift", "Rice", "Hunt", "Price", "Mark",
            "Bell", "Brown", "White", "Green", "Black", "Gray", "Rush", "Ward");

    /** Starts the id of a person named from cited evidence, which no evidence item carries. */
    private static final String OUTSIDER_ID_PREFIX = "outside:";

    /**
     * Where NFL teams play, for the teams called by one word. Advice
     * calls a team by its place, as in "the matchup with Washington", so
     * one of these right after {@link #BEFORE_A_TEAM} is the team and not
     * a player's surname. Anywhere else it is still the surname, so
     * "Washington saw 11 targets" is held to Parker Washington's evidence.
     */
    private static final Set<String> TEAM_PLACES = Set.of(
            "Arizona", "Atlanta", "Baltimore", "Buffalo", "Carolina", "Chicago", "Cincinnati",
            "Cleveland", "Dallas", "Denver", "Detroit", "Houston", "Indianapolis",
            "Jacksonville", "Miami", "Minnesota", "Philadelphia", "Pittsburgh", "Seattle",
            "Tennessee", "Washington");

    /** The words that put a team, not a player, after them. */
    private static final String BEFORE_A_TEAM = "against|at|vs|vs\\.|versus|with|facing|faces|"
            + "plays|playing|visits|hosts|in|to|from|of";

    /**
     * A sentence whose subject is "He" or "His": it is about the player
     * the text named last, whoever else it goes on to name.
     */
    private static final Pattern OPENS_WITH_PRONOUN = Pattern.compile("^\\s*(?:He|His)\\b");

    /** A pronoun that stands for a player the text named earlier. */
    private static final Pattern PRONOUN = Pattern.compile("(?i)\\b(?:he|his|him)\\b");

    private static final Pattern BEFORE_SENTENCE_START = Pattern.compile("(?:^|[.!?\\n])\\s*$");

    /**
     * Where one sentence or line ends; a decimal point is never followed
     * by a space. A line break ends one, because an answer laid out one
     * fact to a line often leaves its lines without a period.
     */
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+|\\s*\\n\\s*");

    private final PlayerDirectoryStore directory;

    /** Checks names against the players {@code directory} knows. */
    public AdviceCheck(PlayerDirectoryStore directory) {
        this.directory = directory;
    }

    /**
     * The outcome of checking one reply.
     *
     * @param <T> the shape the reply is read into
     */
    public sealed interface Verdict<T> {

        /** Returns the rules the answer broke; empty when it passed. */
        List<CheckFailure> failures();

        /** Returns what was wrong, in the words written for the model; empty when it passed. */
        default List<String> messages() {
            return failures().stream().map(CheckFailure::message).toList();
        }

        /**
         * Returns the verdict on an answer read from its reply: passed
         * when there are no failures.
         */
        static <T> Verdict<T> checked(T answer, List<CheckFailure> failures) {
            return failures.isEmpty()
                    ? new Passed<>(answer)
                    : new Failed<>(Optional.of(answer), failures);
        }

        /** Returns the verdict on a reply that could not be read as an answer. */
        static <T> Verdict<T> unreadable(String failure) {
            return new Failed<>(Optional.empty(),
                    List.of(AdviceRule.READABLE.broken(failure)));
        }

        /** An answer that passed every check. */
        record Passed<T>(T answer) implements Verdict<T> {

            @Override
            public List<CheckFailure> failures() {
                return List.of();
            }
        }

        /**
         * A reply that failed at least one check.
         *
         * @param answer the parsed answer, empty when the reply could not
         *        be read as one
         * @param failures never empty
         */
        record Failed<T>(Optional<T> answer, List<CheckFailure> failures) implements Verdict<T> {

            public Failed {
                failures = List.copyOf(failures);
            }
        }
    }

    /** Checks one raw lineup-advice reply against the bundle it was written from. */
    public Verdict<AdviceAnswer> check(EvidenceBundle bundle, String reply) {
        Optional<AdviceAnswer> parsed = parse(reply);
        if (parsed.isEmpty()) {
            return Verdict.unreadable("The answer is not the JSON object the instructions ask "
                    + "for, with a non-empty \"message\".");
        }
        Citations.Stripped message = Citations.strip(parsed.get().message(), bundle);
        AdviceAnswer answer = read(bundle, parsed.get(), message.text());
        return Verdict.checked(answer, checkAnswer(bundle, answer, message.cited()));
    }

    /**
     * Checks an answer another form of advice has already read from its
     * reply, so every form holds its text to the same rules.
     *
     * @return one failure per broken rule; empty when the answer passed
     *         every check
     */
    public List<CheckFailure> checkAnswer(EvidenceBundle bundle, AdviceAnswer answer) {
        return checkAnswer(bundle, answer, Set.of());
    }

    /**
     * Checks an answer whose text had citation lists taken out of it.
     *
     * @param citedInText the evidence ids those lists named; a person
     *        named in one of these items, or in an item a claim cites,
     *        may be named in the message
     * @return as {@link #checkAnswer(EvidenceBundle, AdviceAnswer)}
     */
    public List<CheckFailure> checkAnswer(EvidenceBundle bundle, AdviceAnswer written,
            Set<String> citedInText) {
        AdviceAnswer answer = citingExactIds(bundle, written)
                .withMessage(TelegramHtml.words(written.message()));
        List<CheckFailure> failures = new ArrayList<>();
        List<BundlePlayer> outsiders = citedOutsiders(bundle, answer, citedInText);
        checkPlayers(bundle, answer, outsiders, failures);
        checkQuantities(bundle, answer, outsiders, failures);
        checkClaims(bundle, answer, failures);
        checkComparisons(bundle, answer, failures);
        checkMove(bundle, answer, failures);
        checkPlan(bundle, answer, failures);
        checkConditions(bundle, answer, failures);
        checkBudget(bundle, answer, failures);
        checkVoice(bundle, answer, failures);
        failures.addAll(MatchupWording.failures(written.message()));
        failures.addAll(EstimateWording.failures(bundle, answer.message()));
        failures.addAll(SignWording.failures(bundle, answer.message()));
        return failures;
    }

    /** Returns the answer with every claim's cited ids read by {@link Citations#resolve}. */
    private static AdviceAnswer citingExactIds(EvidenceBundle bundle, AdviceAnswer answer) {
        List<AdviceAnswer.Claim> claims = answer.claims().stream()
                .map(claim -> new AdviceAnswer.Claim(claim.text(), claim.evidence().stream()
                        .map(id -> Citations.resolve(id, bundle))
                        .toList()))
                .toList();
        return new AdviceAnswer(answer.message(), answer.move(), answer.players(), claims,
                answer.comparisons(), answer.plan(), answer.conditions());
    }

    /**
     * Returns the answer with its text replaced, every claim's citation
     * lists taken out, every player written by full name in an id field
     * read as his id, and every bundle player the message names by full
     * name listed in "players" whether or not the model listed him, so
     * the list of who an answer is about never depends on the model
     * remembering it.
     */
    private static AdviceAnswer read(EvidenceBundle bundle, AdviceAnswer answer,
            String message) {
        Map<String, String> names = new LinkedHashMap<>();
        bundle.players().forEach(player -> names.put(player.playerId(), player.fullName()));
        return new AdviceAnswer(message,
                answer.move().map(move -> new LineupMove(NamedIds.resolve(move.start(), names),
                        NamedIds.resolve(move.bench(), names), move.slot())),
                Stream.concat(
                        answer.players().stream().map(id -> NamedIds.resolve(id, names)),
                        bundle.players().stream()
                                .filter(player -> word(player.fullName())
                                        .matcher(TelegramHtml.words(message)).find())
                                .map(BundlePlayer::playerId))
                        .distinct()
                        .toList(),
                Citations.strip(answer.claims(), bundle),
                answer.comparisons().stream()
                        .map(comparison -> new AdviceAnswer.Comparison(
                                NamedIds.resolve(comparison.higher(), names),
                                NamedIds.resolve(comparison.lower(), names), comparison.basis()))
                        .toList(),
                answer.plan(), answer.conditions());
    }

    /**
     * Returns the people outside {@code players} the message may still
     * name: those the Player Directory knows whose full name appears
     * word for word in evidence the answer cites. Each is given an id no
     * evidence item carries, so only an item that names him is about him.
     */
    private List<BundlePlayer> citedOutsiders(EvidenceBundle bundle, AdviceAnswer answer,
            Set<String> citedInText) {
        Set<String> cited = new LinkedHashSet<>(citedInText);
        answer.claims().forEach(claim -> cited.addAll(claim.evidence()));
        List<String> citedText = bundle.evidence().stream()
                .filter(item -> cited.contains(item.id()))
                .flatMap(item -> item.facts().values().stream())
                .toList();
        Set<String> inBundle = bundle.players().stream()
                .map(BundlePlayer::fullName)
                .collect(Collectors.toSet());
        return directoryNames().stream()
                .filter(name -> !inBundle.contains(name))
                .filter(name -> citedText.stream().anyMatch(text -> text.contains(name)))
                .sorted()
                .map(name -> new BundlePlayer(OUTSIDER_ID_PREFIX + name, name, Optional.empty()))
                .toList();
    }

    private void checkPlayers(EvidenceBundle bundle, AdviceAnswer answer,
            List<BundlePlayer> outsiders, List<CheckFailure> failures) {
        String message = answer.message();
        for (String playerId : answer.players()) {
            Optional<BundlePlayer> player = bundle.player(playerId);
            if (player.isEmpty()) {
                failures.add(AdviceRule.PLAYERS.broken(
                        "Player id %s is not in the evidence.".formatted(playerId)));
            } else if (!message.contains(player.get().fullName())) {
                failures.add(AdviceRule.FULL_NAMES.broken("The message never names %s by full name."
                        .formatted(player.get().fullName())));
            }
        }
        for (BundlePlayer player : bundle.players()) {
            int fullName = message.indexOf(player.fullName());
            int surname = firstSurnameOutsideOtherNames(player, bundle, message);
            if (surname >= 0 && (fullName < 0 || surname < fullName)) {
                failures.add(AdviceRule.FULL_NAMES.broken(
                        "Introduce %s by full name before using his surname alone."
                                .formatted(player.fullName())));
            }
        }
        Set<String> nameable = Stream.concat(bundle.players().stream(), outsiders.stream())
                .map(BundlePlayer::fullName)
                .collect(Collectors.toSet());
        directoryNames().stream()
                .filter(name -> !nameable.contains(name))
                .filter(name -> message.contains(name) && word(name).matcher(message).find())
                .forEach(name -> failures.add(AdviceRule.PLAYERS.broken(
                        "The message names %s, who is not in the evidence.".formatted(name))));
    }

    /**
     * Holds every number and rank in the message to the evidence, and
     * every one in a sentence that names players to the evidence about
     * them, so a real stat or rank cannot be pinned on the wrong player.
     * The evidence about a player is every item that names him or his
     * id, every item that names no player, his projection, and the items
     * cited by claims about him. A sentence that opens with "He" or "His"
     * is also about whoever the text named last, and so are the words a
     * sentence writes after "he", "his" or "him" and before its first
     * name. A person named from cited evidence is held to the items that
     * name him.
     */
    private void checkQuantities(EvidenceBundle bundle, AdviceAnswer answer,
            List<BundlePlayer> outsiders, List<CheckFailure> failures) {
        Set<Quantity> known = bundle.quantities();
        String message = quantityText(bundle, answer.message());
        Quantity.in(message).stream()
                .filter(stated -> !known.contains(stated.quantity()))
                .map(Quantity.Stated::describe)
                .distinct()
                .forEach(stated -> failures.add(AdviceRule.NUMBERS.broken(
                        "The %s is not in the evidence.".formatted(stated))));
        Ordinal.vagueIn(answer.message()).stream()
                .distinct()
                .forEach(vague -> failures.add(AdviceRule.RANK_WORDING.broken(
                        ("Write each rank as the evidence writes it, "
                        + "such as 3rd or 5th from the bottom, not \"%s\".").formatted(vague))));
        List<BundlePlayer> nameable = Stream.concat(bundle.players().stream(),
                outsiders.stream()).toList();
        List<BundlePlayer> namedLast = List.of();
        Set<BundlePlayer> introduced = new HashSet<>();
        for (String sentence : SENTENCE_END.split(message)) {
            nameable.stream()
                    .filter(player -> sentence.contains(player.fullName()))
                    .forEach(introduced::add);
            List<BundlePlayer> inSentence = nameable.stream()
                    .filter(player -> names(sentence, player))
                    .filter(player -> !isNamesakesSurname(player, nameable, introduced))
                    .toList();
            if (inSentence.isEmpty()) {
                continue;
            }
            List<BundlePlayer> withLast = Stream.concat(inSentence.stream(),
                    namedLast.stream()).distinct().toList();
            int firstName = firstNameAt(sentence, inSentence);
            Matcher pronoun = PRONOUN.matcher(sentence);
            if (OPENS_WITH_PRONOUN.matcher(sentence).find()) {
                checkAbout(bundle, answer, sentence, withLast, known, failures);
                namedLast = withLast;
            } else if (pronoun.find() && pronoun.start() < firstName) {
                checkAbout(bundle, answer, sentence.substring(0, firstName), withLast, known,
                        failures);
                checkAbout(bundle, answer, sentence.substring(firstName), inSentence, known,
                        failures);
                namedLast = withLast;
            } else {
                checkAbout(bundle, answer, sentence, inSentence, known, failures);
                namedLast = inSentence;
            }
        }
    }

    /** Holds the text's known numbers and ranks to the evidence about the players. */
    private static void checkAbout(EvidenceBundle bundle, AdviceAnswer answer, String text,
            List<BundlePlayer> named, Set<Quantity> known, List<CheckFailure> failures) {
        Set<Quantity> about = quantitiesAbout(bundle, answer, named);
        Quantity.in(text).stream()
                .filter(stated -> known.contains(stated.quantity()))
                .filter(stated -> !about.contains(stated.quantity()))
                .map(Quantity.Stated::describe)
                .distinct()
                .forEach(stated -> failures.add(AdviceRule.NUMBERS.broken(
                        "The %s is not in the evidence about %s.".formatted(stated,
                                named.stream().map(BundlePlayer::fullName)
                                        .collect(Collectors.joining(" or "))))));
    }

    /**
     * Returns a failure for each number that a sentence
     * about several players puts beside the wrong one. A number must be in the
     * evidence about the player named last before it or next after it.
     */
    public static List<CheckFailure> misattributed(EvidenceBundle bundle, AdviceAnswer answer) {
        AdviceAnswer withoutClaims = new AdviceAnswer(answer.message(), answer.move(),
                answer.players(), List.of(), answer.comparisons(), answer.plan(),
                answer.conditions());
        Set<Quantity> known = Quantity.of(bundle.evidence().stream());
        List<CheckFailure> failures = new ArrayList<>();
        for (String sentence : SENTENCE_END.split(TelegramHtml.words(answer.message()))) {
            List<Mention> mentions = bundle.players().stream()
                    .filter(AdviceCheck::hasSurname)
                    .flatMap(player -> surname(lastName(player.fullName())).matcher(sentence)
                            .results().map(found -> new Mention(player, found.end())))
                    .sorted(Comparator.comparingInt(Mention::end))
                    .toList();
            if (mentions.stream().map(Mention::player).distinct().count() < 2) {
                continue;
            }
            int from = 0;
            for (int next = 0; next <= mentions.size(); next++) {
                int to = next < mentions.size() ? mentions.get(next).end() : sentence.length();
                checkAbout(bundle, withoutClaims, sentence.substring(from, to),
                        mentions.subList(Math.max(0, next - 1), Math.min(next + 1, mentions.size()))
                                .stream().map(Mention::player).distinct().toList(),
                        known, failures);
                from = to;
            }
        }
        return failures;
    }

    private record Mention(BundlePlayer player, int end) {
    }

    private static Set<Quantity> quantitiesAbout(EvidenceBundle bundle, AdviceAnswer answer,
            List<BundlePlayer> named) {
        Set<String> cited = answer.claims().stream()
                .filter(claim -> named.stream().anyMatch(player -> names(claim.text(), player)))
                .flatMap(claim -> claim.evidence().stream())
                .collect(Collectors.toSet());
        Set<Quantity> about = new HashSet<>(Quantity.of(bundle.evidence().stream()
                .filter(item -> cited.contains(item.id())
                        || named.stream().anyMatch(player -> about(item, player))
                        || bundle.players().stream().noneMatch(player -> about(item, player)))));
        about.addAll(Quantity.amountsOf(Stream.concat(
                named.stream().flatMap(player -> player.projectedPoints().stream()),
                bundle.kickoffPhrase().stream())));
        return about;
    }

    private static boolean about(EvidenceItem item, BundlePlayer player) {
        return Arrays.asList(item.id().split("-")).contains(player.playerId())
                || item.facts().values().stream().anyMatch(value ->
                        value.equals(player.playerId()) || value.contains(player.fullName()));
    }

    /**
     * Returns where the sentence first names one of the players, by full
     * name or surname. The words before it can only be about a player
     * named earlier, so "his 13 targets" there is that earlier player's.
     */
    private static int firstNameAt(String sentence, List<BundlePlayer> named) {
        return named.stream()
                .mapToInt(player -> {
                    int fullName = sentence.indexOf(player.fullName());
                    Matcher surname = surname(lastName(player.fullName())).matcher(sentence);
                    return fullName >= 0 ? fullName
                            : surname.find() ? surname.start() : sentence.length();
                })
                .min()
                .orElse(sentence.length());
    }

    /**
     * Returns whether a surname in the text so far belongs to another
     * player: this one has not been written by full name and a player
     * who shares his surname has, so "Robinson" after "Wandale Robinson"
     * is not Bijan Robinson and Bijan Robinson's numbers do not back it.
     */
    private static boolean isNamesakesSurname(BundlePlayer player, List<BundlePlayer> nameable,
            Set<BundlePlayer> introduced) {
        String lastName = lastName(player.fullName());
        return !introduced.contains(player) && nameable.stream()
                .anyMatch(other -> introduced.contains(other)
                        && lastName(other.fullName()).equals(lastName));
    }

    private static boolean names(String text, BundlePlayer player) {
        return text.contains(player.fullName())
                || hasSurname(player)
                        && surname(lastName(player.fullName())).matcher(text).find();
    }

    /**
     * Returns whether the last word of his name can stand alone as his
     * name. A number cannot, as in "RB Depth 12": the same digits written
     * anywhere else are a figure, not him.
     */
    private static boolean hasSurname(BundlePlayer player) {
        return !NUMBER.matcher(lastName(player.fullName())).matches();
    }

    /**
     * Returns the pattern for a surname used as a name: the whole word,
     * and for a surname that is also where a team plays, not right
     * after a word that puts a team there.
     */
    private static Pattern surname(String lastName) {
        return TEAM_PLACES.contains(lastName)
                ? Pattern.compile("(?<!\\b(?:" + BEFORE_A_TEAM + ") )\\b"
                        + Pattern.quote(lastName) + "\\b")
                : word(lastName);
    }

    /**
     * Returns the text as its numbers are read: evidence ids and the
     * weeks the evidence covers blanked, since neither is a figure the
     * text states.
     */
    private static String quantityText(EvidenceBundle bundle, String text) {
        return WeekMentions.masked(Citations.masked(text, bundle), WeekMentions.covered(bundle));
    }

    private void checkClaims(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        for (AdviceAnswer.Claim claim : answer.claims()) {
            if (claim.evidence().isEmpty()) {
                failures.add(AdviceRule.CLAIMS.broken(
                        "The claim \"%s\" cites no evidence.".formatted(claim.text())));
                continue;
            }
            List<EvidenceItem> cited = new ArrayList<>();
            for (String id : claim.evidence()) {
                bundle.item(id).ifPresentOrElse(cited::add,
                        () -> failures.add(AdviceRule.CLAIMS.broken(
                        "The claim \"%s\" cites evidence %s, which does not exist."
                                .formatted(claim.text(), id))));
            }
            Set<Quantity> supported = Quantity.of(cited.stream());
            Quantity.in(quantityText(bundle, claim.text())).stream()
                    .filter(stated -> !supported.contains(stated.quantity()))
                    .map(Quantity.Stated::describe)
                    .distinct()
                    .forEach(stated -> failures.add(AdviceRule.CLAIMS.broken(
                            "The claim \"%s\" states the %s, which its cited evidence does not."
                                    .formatted(claim.text(), stated))));
            cited.forEach(item -> matchupSubject(bundle, item)
                    .filter(player -> !names(claim.text(), player))
                    .ifPresent(player -> failures.add(AdviceRule.CLAIMS.broken(
                            ("The claim \"%s\" cites %s, which is "
                            + "about %s, so the claim must name him.").formatted(claim.text(),
                                            item.id(), player.fullName())))));
        }
    }

    /**
     * Returns the player a matchup item is about. Every matchup item's id
     * ends in its player's id, as {@code matchup-<fact>-<playerId>}.
     */
    private static Optional<BundlePlayer> matchupSubject(EvidenceBundle bundle,
            EvidenceItem item) {
        if (!item.id().startsWith(MATCHUP_PREFIX)) {
            return Optional.empty();
        }
        return bundle.player(item.id().substring(item.id().lastIndexOf('-') + 1));
    }

    private void checkComparisons(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        for (AdviceAnswer.Comparison comparison : answer.comparisons()) {
            if (!PROJECTION.equals(comparison.basis())) {
                failures.add(AdviceRule.COMPARISONS.broken(
                        "The evidence supports only projection comparisons, not \"%s\"."
                                .formatted(comparison.basis())));
                continue;
            }
            Optional<BigDecimal> higher = projection(bundle, comparison.higher(), failures);
            Optional<BigDecimal> lower = projection(bundle, comparison.lower(), failures);
            if (higher.isPresent() && lower.isPresent()
                    && higher.get().compareTo(lower.get()) <= 0) {
                failures.add(AdviceRule.COMPARISONS.broken(
                        "%s does not project higher than %s.".formatted(
                        name(bundle, comparison.higher()), name(bundle, comparison.lower()))));
            }
        }
    }

    private static Optional<BigDecimal> projection(EvidenceBundle bundle, String playerId,
            List<CheckFailure> failures) {
        Optional<BundlePlayer> player = bundle.player(playerId);
        if (player.isEmpty()) {
            failures.add(AdviceRule.COMPARISONS.broken(
                    "Player id %s is not in the evidence.".formatted(playerId)));
            return Optional.empty();
        }
        if (player.get().projectedPoints().isEmpty()) {
            failures.add(AdviceRule.COMPARISONS.broken(
                    "%s has no projection, so no projection comparison can name him."
                            .formatted(player.get().fullName())));
            return Optional.empty();
        }
        return player.get().projectedPoints().map(BigDecimal::new);
    }

    private static void checkMove(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        if (answer.move().isEmpty()) {
            if (!bundle.noChangeAllowed()) {
                failures.add(AdviceRule.MOVE.broken(
                        "The answer recommends no change, but the lineup must change: "
                                + "choose one of the legal moves."));
            }
            return;
        }
        LineupMove move = answer.move().get();
        if (!bundle.legalMoves().contains(move)) {
            failures.add(AdviceRule.MOVE.broken(
                    "The move \"%s\" is not legal. The legal moves are: %s.".formatted(
                            move.describe(), bundle.legalMoves().isEmpty() ? "none"
                                    : bundle.legalMoves().stream().map(LineupMove::describe)
                                            .collect(Collectors.joining("; ")))));
        }
    }

    private static void checkPlan(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        if (bundle.rosterPlans().isEmpty()) {
            answer.plan().ifPresent(plan -> failures.add(AdviceRule.PLAN.broken(
                    "There are no roster plans to choose from; set \"plan\" to null.")));
            return;
        }
        String ids = bundle.rosterPlans().stream()
                .map(plan -> "\"" + plan.id() + "\"")
                .collect(Collectors.joining(", "));
        // A plan id such as "ir-add" is code, while "hold" or "drop" is also a plain word.
        bundle.rosterPlans().stream()
                .map(RosterPlan::id)
                .filter(id -> id.contains("-") && answer.message().contains(id))
                .forEach(id -> failures.add(AdviceRule.PLAN.broken(
                        ("The message writes the plan id \"%s\". Say the "
                                + "plan in plain words instead.").formatted(id))));
        if (answer.plan().isEmpty()) {
            failures.add(AdviceRule.PLAN.broken(
                    "Choose one roster plan in \"plan\". The legal plans are: %s."
                            .formatted(ids)));
            return;
        }
        Optional<RosterPlan> plan = bundle.rosterPlan(answer.plan().get());
        if (plan.isEmpty()) {
            failures.add(AdviceRule.PLAN.broken(
                    "The plan \"%s\" is not legal. The legal plans are: %s."
                            .formatted(answer.plan().get(), ids)));
            return;
        }
        Stream.of(plan.get().drop(), plan.get().add())
                .flatMap(Optional::stream)
                .filter(playerId -> !answer.players().contains(playerId)
                        || bundle.player(playerId)
                                .filter(player -> answer.message().contains(player.fullName()))
                                .isEmpty())
                .forEach(playerId -> failures.add(AdviceRule.FULL_NAMES.broken(
                        "The plan \"%s\" moves %s, so the message must name him by full name."
                                .formatted(plan.get().id(), name(bundle, playerId)))));
        Set<String> involved = new HashSet<>();
        involved.add(bundle.players().getFirst().playerId());
        plan.get().drop().ifPresent(involved::add);
        plan.get().add().ifPresent(involved::add);
        answer.move().ifPresent(move -> {
            involved.add(move.start());
            involved.add(move.bench());
        });
        answer.players().stream()
                .filter(playerId -> !involved.contains(playerId))
                .filter(playerId -> bundle.player(playerId).isPresent())
                .forEach(playerId -> failures.add(AdviceRule.PLAYERS.broken(
                        ("The message names %s, but the advice "
                        + "recommends no lineup move or roster plan that involves him. Name "
                                + "another player only when the advice moves him.")
                                .formatted(name(bundle, playerId)))));
    }

    private static void checkConditions(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        answer.conditions().stream()
                .filter(condition -> !bundle.unknowns().contains(condition))
                .forEach(condition -> failures.add(AdviceRule.CONDITIONS.broken(
                        "The condition %s is not one of the unknowns in the evidence."
                                .formatted(condition))));
        bundle.unknowns().stream()
                .filter(unknown -> !answer.conditions().contains(unknown))
                .forEach(unknown -> failures.add(AdviceRule.CONDITIONS.broken(
                        ("The advice depends on %s, which no source "
                        + "supplied: say in the message what is missing and what would change "
                                + "your call, and list %s in \"conditions\".").formatted(
                                bundle.item(unknown).map(item -> item.facts().get("missing"))
                                                .orElse(unknown), unknown))));
    }

    private static void checkBudget(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        Matcher dollars = DOLLARS.matcher(answer.message());
        while (dollars.find()) {
            int amount = Integer.parseInt(dollars.group(1));
            if (bundle.budget().isEmpty()) {
                failures.add(AdviceRule.BUDGET.broken(
                        "The message states $%d, but no budget is in the evidence."
                                .formatted(amount)));
            } else if (amount > bundle.budget().get()) {
                failures.add(AdviceRule.BUDGET.broken(
                        "The message states $%d, more than the verified budget of $%d."
                                .formatted(amount, bundle.budget().get())));
            }
        }
    }

    private static void checkVoice(EvidenceBundle bundle, AdviceAnswer answer,
            List<CheckFailure> failures) {
        String message = answer.message();
        if (LOCK.matcher(message).find()) {
            failures.add(AdviceRule.VOICE.broken("Never say \"lock\"; say when the game starts."));
        }
        if (CONFIDENCE_LABEL.matcher(message).find()) {
            failures.add(AdviceRule.VOICE.broken(
                    "Never write a confidence label; name the specific uncertainty."));
        }
        Citations.quoted(message, bundle).forEach(id -> failures.add(AdviceRule.VOICE.broken(
                ("The message writes out "
                        + "evidence id %s: cite evidence only in \"claims\", never in the text the "
                        + "user reads.").formatted(id))));
        bundle.kickoffPhrase()
                .filter(phrase -> !message.toLowerCase().contains(phrase.toLowerCase()))
                .ifPresent(phrase -> failures.add(AdviceRule.KICKOFF.broken(
                        "The message must say \"%s\".".formatted(phrase))));
        if (message.length() > bundle.maxLength()) {
            failures.add(AdviceRule.LENGTH.broken("The message is %d characters; the limit is %d."
                    .formatted(message.length(), bundle.maxLength())));
        }
    }

    private Collection<String> directoryNames() {
        return directory.read()
                .map(stored -> stored.players().values().stream()
                        .map(DirectoryPlayer::fullName)
                        .filter(name -> name != null && name.contains(" "))
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    private static Optional<AdviceAnswer> parse(String reply) {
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
        if (!root.isObject() || !root.path("message").isTextual()
                || root.path("message").asText().isBlank()) {
            return Optional.empty();
        }
        JsonNode move = root.path("move");
        Optional<LineupMove> lineupMove = move.isObject()
                ? Optional.of(new LineupMove(text(move, "start"), text(move, "bench"),
                        text(move, "slot")))
                : Optional.empty();
        List<AdviceAnswer.Claim> claims = new ArrayList<>();
        root.path("claims").forEach(claim -> claims.add(new AdviceAnswer.Claim(
                claim.path("text").asText(""), strings(claim.path("evidence")))));
        List<AdviceAnswer.Comparison> comparisons = new ArrayList<>();
        root.path("comparisons").forEach(comparison -> comparisons.add(
                new AdviceAnswer.Comparison(text(comparison, "higher"),
                        text(comparison, "lower"), text(comparison, "basis"))));
        return Optional.of(new AdviceAnswer(root.path("message").asText(), lineupMove,
                strings(root.path("players")), claims, comparisons,
                Optional.ofNullable(text(root, "plan")), strings(root.path("conditions"))));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isValueNode() && !value.isNull() ? value.asText() : null;
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static String name(EvidenceBundle bundle, String playerId) {
        return bundle.player(playerId).map(BundlePlayer::fullName).orElse(playerId);
    }

    private static int firstSurnameOutsideOtherNames(BundlePlayer player, EvidenceBundle bundle,
            String message) {
        if (!hasSurname(player)) {
            return -1;
        }
        String lastName = lastName(player.fullName());
        boolean commonWord = COMMON_WORD_SURNAMES.contains(lastName);
        List<String> namesakes = bundle.players().stream()
                .map(BundlePlayer::fullName)
                .filter(name -> !name.equals(player.fullName())
                        && lastName(name).equals(lastName))
                .toList();
        Matcher surname = surname(lastName).matcher(message);
        while (surname.find()) {
            int at = surname.start();
            if (commonWord && opensASentence(message, at)) {
                continue;
            }
            if (namesakes.stream().anyMatch(name -> introducedBefore(message, name, at))) {
                continue;
            }
            if (!insideAnotherName(player, bundle, message, at)) {
                return at;
            }
        }
        return -1;
    }

    /** Returns whether the position falls inside another bundle player's full name. */
    private static boolean insideAnotherName(BundlePlayer player, EvidenceBundle bundle,
            String message, int at) {
        return bundle.players().stream()
                .map(BundlePlayer::fullName)
                .filter(name -> !name.equals(player.fullName()))
                .anyMatch(name -> word(name).matcher(message).results()
                        .anyMatch(other -> other.start() <= at && at < other.end()));
    }

    /** Returns whether the full name is written before the position, so a surname there is his. */
    private static boolean introducedBefore(String message, String fullName, int at) {
        int introduced = message.indexOf(fullName);
        return introduced >= 0 && introduced + fullName.length() <= at;
    }

    private static boolean opensASentence(String message, int at) {
        return BEFORE_SENTENCE_START.matcher(message.substring(0, at)).find();
    }

    private static String lastName(String fullName) {
        return BundlePlayer.surname(fullName);
    }

    private static Pattern word(String text) {
        return Pattern.compile("\\b" + Pattern.quote(text) + "\\b");
    }
}
