package otto.draft;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import otto.advice.Ordinal;
import otto.market.DraftPick;

/** Reads which draft pick the user's words name. */
final class PickWords {

    private static final List<String> ORDINALS = List.of("first", "second", "third", "fourth",
            "fifth", "sixth", "seventh", "eighth", "ninth", "tenth", "eleventh", "twelfth");

    private static final Pattern YEAR = Pattern.compile("(?:\\b20|['\u2019])(\\d\\d)\\b");
    private static final Pattern NEXT_YEAR = Pattern.compile("\\bnext (?:year|season)\\b");
    private static final Pattern PLACED = Pattern.compile("\\b(\\d{1,2})\\.(\\d{1,2})\\b");
    private static final Pattern ROUND = Pattern.compile(
            "\\b(\\d{1,2})(?:st|nd|rd|th) (?:round|rounder|rd)\\b|\\b(?:round|rd) (\\d{1,2})\\b");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,3}");
    private static final Pattern NO_PICK = Pattern.compile(
            "(?:[^a-z\\d]|\\b(?:pick|draft|in|the|my|next|s)\\b)*");

    private static final Pattern OVERALL_OR_PLAIN_NUMBER = Pattern.compile("\\boverall\\b|\\d\\b");
    private static final Pattern ORDINAL_PICK = Pattern.compile("\\d(?:st|nd|rd|th) pick\\b");
    private static final Pattern HIS = Pattern.compile("\\bmy (?:[a-z]+ )?\\d");

    private PickWords() {
    }

    sealed interface Named {

        /** His next pick, which is what words that name none mean. */
        record Next() implements Named {
        }

        /** @param number the pick's place in the whole draft, from 1 */
        record Overall(int number) implements Named {
        }

        /** @param place the pick's place in its round, from 1 */
        record Placed(int round, int place) implements Named {
        }

        /** His own pick in a round. */
        record InRound(int round, Optional<DraftPick.Slot> slot) implements Named {
        }

        /** No pick, or more than one. */
        record Unclear() implements Named {
        }
    }

    /**
     * Returns the year of the draft the words name, empty when they name none.
     *
     * @param nextYear the year of the draft "next year" means
     */
    static Optional<Integer> year(String words, int nextYear) {
        Matcher year = YEAR.matcher(words);
        return year.find() ? Optional.of(2000 + Integer.parseInt(year.group(1)))
                : NEXT_YEAR.matcher(words.toLowerCase(Locale.ROOT)).find()
                        ? Optional.of(nextYear) : Optional.empty();
    }

    /**
     * Reads the user's words. "3rd pick", "3rd overall" and "pick 3" are the
     * third pick of the whole draft. "3rd round" and "my 3rd" are his pick in
     * round 3, and so is a plain "3rd" in a draft that has a round 3.
     *
     * @param rounds how many rounds the draft has
     */
    static Named read(String words, int rounds) {
        String text = numerals(NEXT_YEAR.matcher(YEAR.matcher(words.toLowerCase(Locale.ROOT))
                .replaceAll("")).replaceAll(""));
        Matcher placed = PLACED.matcher(text);
        if (placed.find()) {
            return numbers(placed.replaceFirst("")).isEmpty() ? new Named.Placed(
                    Integer.parseInt(placed.group(1)), Integer.parseInt(placed.group(2)))
                    : new Named.Unclear();
        }
        Matcher round = ROUND.matcher(text);
        if (round.find()) {
            int number = Integer.parseInt(Optional.ofNullable(round.group(1))
                    .orElseGet(() -> round.group(2)));
            List<Integer> places = numbers(round.replaceFirst(""));
            return switch (places.size()) {
                case 0 -> new Named.InRound(number, slot(text));
                case 1 -> new Named.Placed(number, places.getFirst());
                default -> new Named.Unclear();
            };
        }
        List<Integer> numbers = numbers(text);
        if (numbers.isEmpty() && NO_PICK.matcher(text).matches()) {
            return new Named.Next();
        }
        return numbers.size() == 1 ? withoutRoundWord(numbers.getFirst(), text, rounds)
                : new Named.Unclear();
    }

    private static Named withoutRoundWord(int number, String text, int rounds) {
        boolean overall = OVERALL_OR_PLAIN_NUMBER.matcher(text).find();
        boolean his = HIS.matcher(text).find() || slot(text).isPresent();
        boolean plain = number <= rounds && !ORDINAL_PICK.matcher(text).find();
        return !overall && (his || plain) ? new Named.InRound(number, slot(text))
                : new Named.Overall(number);
    }

    private static String numerals(String words) {
        String text = words.replace('-', ' ');
        for (int index = 0; index < ORDINALS.size(); index++) {
            text = text.replaceAll("\\b" + ORDINALS.get(index) + "\\b", Ordinal.of(index + 1));
        }
        return text.replaceAll("\\s+", " ").strip();
    }

    private static List<Integer> numbers(String text) {
        return NUMBER.matcher(text).results().map(number -> Integer.parseInt(number.group()))
                .toList();
    }

    private static Optional<DraftPick.Slot> slot(String text) {
        return Stream.of(DraftPick.Slot.values()).filter(slot -> Pattern.compile(
                "\\b" + slot.name().toLowerCase(Locale.ROOT)).matcher(text).find()).findFirst();
    }
}
