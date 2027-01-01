package otto.dynasty;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.research.PlayerResearch;
import otto.research.ResearchItem;

import static otto.advice.CodeWritten.lastName;

/**
 * What recent news says about where a player plays next season. A headline
 * is often the only place a story states its news, so both are read.
 *
 * @param tag his team might use the franchise tag to keep him
 * @param newDeal he has just been signed, extended or tagged, so the
 *        contract file may still list his old deal
 * @param newDealAt when that story was published, empty without one
 * @param retiring he might retire
 * @param notBack he is away from his team for personal reasons and isn't
 *        expected back this season
 * @param healthy he should be healthy for next season
 */
record PlayerNews(Optional<Report> tag, Optional<Report> newDeal,
        Optional<Instant> newDealAt, Optional<Report> retiring, Optional<Report> notBack,
        Optional<Report> healthy) {

    private static final Duration DEAL_WINDOW = Duration.ofDays(60);
    private static final Duration AWAY_WINDOW = Duration.ofDays(21);
    private static final Duration HEALTH_WINDOW = Duration.ofDays(120);

    private static final Pattern SENTENCE_END = Pattern.compile(
            "(?<=[.!?])(?<!\\b[A-Z]\\.)\\s+(?=[\"A-Z])");

    private static final Pattern DENIED = Pattern.compile("(?i)\\b(?:not|never|no|unlikely"
            + "|without|denie[sd]|\\w+n't|fail\\w*|declin\\w*|refus\\w*|reject\\w*|yet|stall\\w*"
            + "|far apart)\\b");
    private static final Pattern MAYBE = Pattern.compile("(?i)\\b(?:could|may|might|consider\\w*"
            + "|willing|likely|expected|candidate|plan\\w*|open to|hop(?:e|es|ing)|talks?|want\\w*"
            + "|seek\\w*|if)\\b");

    private static final Pattern TAG = Pattern.compile("(?i)\\bfranchise[- ]tag");
    private static final Pattern TAG_MOVE = Pattern.compile("(?i)\\b(?:plac(?:e[sd]?|ing)"
            + "|us(?:e[sd]?|ing)|appl(?:y|ies|ied|ying)|put(?:s|ting)?)\\b.{0,25}?\\bfranchise[- ]tag"
            + "|\\bfranchise[- ]tag(?:ged|ging|s)?\\s(?:him\\b|candidate|(?-i:[A-Z]))"
            + "|\\bcandidate for the franchise[- ]tag");

    /** The words allowed between "signs" and "extension", so a stray "contract" isn't a deal. */
    private static final String TERMS = "(?:\\s(?!(?:on|in|of|for|after|before|amid|year|yards)\\b)"
            + "[\\w$.,'-]+){0,6}?\\s(?:extension|deal|contract)\\b(?! year)";
    private static final Pattern DEAL = Pattern.compile("(?i)\\b(?:sign(?:s|ed)?|agree[sd]?"
            + "|ink(?:s|ed)?|finalize[sd]?|land(?:s|ed)?|reach(?:es|ed)?)" + TERMS
            + "|\\bagree[sd]? to terms\\b|\\bsign(?:s|ed) with\\b");

    private static final Pattern SIGNED_SOMEONE = Pattern.compile("(?i)\\b(?:sign(?:s|ed)?"
            + "|ink(?:s|ed)?|land(?:s|ed)?)\\s(?!with\\b)(?<who>(?:(?!(?:extension|deal|contract|to)\\b)"
            + "[\\w$.,'\u2019-]+\\s){1,6})to\\b"
            + "|\\bagree[sd]? to (?:terms|(?:\\S+\\s){0,5}(?:extension|deal|contract)) with\\s"
            + "(?<with>[^,;]+)");
    private static final Pattern ANOTHER_EVENT = Pattern.compile("(?i)\\b(?:after|as|when|while"
            + "|before|since|on|following|amid)\\b");

    private static final Pattern RETIRING = Pattern.compile("(?i)\\bretir(?:e|es|ing|ement)\\b"
            + "|\\bwalk(?:ing)? away from football\\b");
    private static final Pattern STAYING = Pattern.compile("(?i)\\b(?:return\\w*|instead of|against"
            + "|end(?:s|ed|ing)|shut\\w*|another (?:season|year)|dismiss\\w*|put\\w* to rest"
            + "|rul\\w+ out|out of retirement)\\b");
    private static final String LEANING = "(?<between>[^.;]{0,40}?)\\b(?i:could|may|might|will"
            + "|consider\\w*|contemplat\\w+|mull\\w*|weigh\\w*|hint\\w*|plan\\w*|likely|expected"
            + "|decid\\w+|announc\\w+|retires|retiring)\\b"
            + "(?:(?!\\b(?i:after|when|since|if)\\b)[^.;]){0,40}?"
            + "(?:(?<=(?i:retires|retiring))|\\b(?i:retir(?:e|ing|ement)|walk(?:ing)? away)\\b)";
    private static final Pattern A_NAME = Pattern.compile("\\b[A-Z][a-z]+");

    private static final Pattern PERSONAL = Pattern.compile("(?i)\\bpersonal"
            + "(?: (?:reasons?|matters?|issues?|leave)\\b|\\))");
    private static final Pattern NOT_BACK = Pattern.compile("(?i)(?:n't|\\bnot) expected (?:to play"
            + "|back|to return)(?: again)? (?:this (?:season|year)|in 20\\d\\d)\\b");
    private static final Pattern HEALTHY = Pattern.compile("(?i)\\b(?:expected|should|on track)\\b"
            + ".*\\b(?:healthy|ready|full-go)\\b.*\\b(20\\d\\d|next) season\\b");
    private static final Pattern MIGHT_MISS = Pattern.compile("(?i)\\b(?:may|might|could|miss\\w*"
            + "|at some point)\\b");

    private static final Pattern PRONOUN = Pattern.compile("(?i)\\b(?:he|him|his)\\b");

    static PlayerNews of(PlayerResearch research, String player, Instant now) {
        Reader reader = new Reader(research, lastName(player), now);
        List<Said> tags = reader.within(DEAL_WINDOW).filter(said -> said.matches(TAG)).toList();
        Optional<Said> tagged = tags.stream().findFirst().filter(Said::headline)
                .filter(said -> said.matches(TAG_MOVE) && !said.maybe() && !said.denied())
                .filter(said -> said.leadsWithHim(TAG_MOVE, lastName(player)));
        Optional<Said> newDeal = tagged.or(() -> reader.within(DEAL_WINDOW).filter(Said::headline)
                .filter(said -> said.signedHim(lastName(player)) && !said.maybe()
                        && !said.denied())
                .findFirst());
        Set<ResearchItem> personal = reader.within(AWAY_WINDOW)
                .filter(said -> said.matches(PERSONAL)).map(Said::story)
                .collect(Collectors.toSet());
        int next = NflYear.at(now).next();
        return new PlayerNews(
                tags.stream().filter(said -> said.denied()
                                || said.credited() && said.matches(TAG_MOVE)).findFirst()
                        .filter(said -> said.maybe() && !said.denied()).map(Said::report),
                newDeal.map(Said::report), newDeal.map(said -> said.story().published()),
                reader.within(AWAY_WINDOW).filter(said -> said.matches(RETIRING))
                        .filter(said -> said.staying() || said.leaningToRetire(lastName(player)))
                        .findFirst().filter(said -> !said.staying()).map(Said::report),
                creditedFirst(reader.within(AWAY_WINDOW)
                        .filter(said -> personal.contains(said.story())
                                && said.matches(NOT_BACK))),
                creditedFirst(reader.within(HEALTH_WINDOW)
                        .filter(said -> said.healthyFor(next) && !said.denied())));
    }

    /** Returns the headlines and sentences about him in original stories, newest story first. */
    static List<String> sentences(PlayerResearch research, String player, Instant now,
            Duration window) {
        return new Reader(research, lastName(player), now).within(window).map(Said::text).toList();
    }

    private static Optional<Report> creditedFirst(Stream<Said> said) {
        return said.min(Comparator.comparing((Said each) -> !each.credited())).map(Said::report);
    }

    /** Returns true when it isn't clear he plays for his team next season. */
    boolean inDoubt() {
        return retiring.isPresent() || notBack.isPresent();
    }

    /**
     * One sentence of a story, or its headline.
     *
     * @param report who the sentence credits, or for a headline who the
     *        story does
     */
    private record Said(ResearchItem story, String text, boolean headline, Report report) {

        boolean matches(Pattern pattern) {
            return pattern.matcher(text).find();
        }

        /** Returns true when the headline says he signed, not someone else it mentions. */
        boolean signedHim(String surname) {
            Matcher signing = SIGNED_SOMEONE.matcher(text);
            if (signing.find()) {
                String who = signing.group("who");
                if (who != null) {
                    return who.contains(surname);
                }
                if (signing.group("with").contains(surname)) {
                    return true;
                }
            }
            return leadsWithHim(DEAL, surname);
        }

        /** Returns true when the event is his: no other event comes between him and it. */
        boolean leadsWithHim(Pattern event, String surname) {
            Matcher happened = event.matcher(text);
            if (!happened.find()) {
                return false;
            }
            Matcher him = Pattern.compile("\\b" + Pattern.quote(surname) + "\\b(?!['\u2019]s)")
                    .matcher(text);
            if (!him.find()) {
                return false;
            }
            return him.start() >= happened.start() && event == TAG_MOVE
                    || him.end() <= happened.start() && !ANOTHER_EVENT.matcher(
                            text.substring(him.end(), happened.start())).find()
                    || him.start() >= happened.start() && him.end() <= happened.end();
        }

        boolean staying() {
            return denied() || matches(STAYING);
        }

        /** Returns true when he is the one who might retire, not someone else in the story. */
        boolean leaningToRetire(String surname) {
            Matcher leaning = Pattern.compile("(?:\\b" + Pattern.quote(surname)
                    + "\\b(?!['\u2019]s)|^He\\b)" + LEANING).matcher(text);
            return leaning.find()
                    && (headline || !A_NAME.matcher(leaning.group("between")).find());
        }

        boolean healthyFor(int season) {
            Matcher healthy = HEALTHY.matcher(text);
            if (!healthy.find() || matches(MIGHT_MISS)) {
                return false;
            }
            String named = healthy.group(1).toLowerCase(Locale.ROOT);
            return named.equals("next") ? NflYear.at(story.published()).next() == season
                    : Integer.parseInt(named) == season;
        }

        boolean maybe() {
            return matches(MAYBE);
        }

        boolean denied() {
            return matches(DENIED);
        }

        boolean credited() {
            return report.reporter().isPresent();
        }
    }

    private record Reader(PlayerResearch research, String surname, Instant now) {

        Stream<Said> within(Duration window) {
            return research.items().stream().filter(ResearchItem::original)
                    .filter(item -> item.published() != null && !item.published().isAfter(now)
                            && item.published().isAfter(now.minus(window)))
                    .flatMap(this::said);
        }

        private Stream<Said> said(ResearchItem item) {
            String detail = Objects.requireNonNullElse(item.detail(), "");
            List<String> sentences = List.of(SENTENCE_END.split(detail));
            Report lead = Report.in(sentences.getFirst());
            return Stream.concat(Stream.ofNullable(item.headline())
                            .map(headline -> new Said(item, headline, true, lead)),
                    sentences.stream().map(text -> new Said(item, text, false,
                            Report.in(text))))
                    .filter(said -> said.text().contains(surname)
                            || said.matches(PRONOUN));
        }
    }
}
