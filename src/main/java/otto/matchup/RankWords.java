package otto.matchup;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import otto.advice.Ordinal;
import otto.format.Dot;

/**
 * The words every ranked fact is written in, shared by the matchup
 * evidence and the league-rank tool so that a rank reads the same
 * wherever the model meets it.
 */
public final class RankWords {

    private RankWords() {
    }

    /** Returns what the ranking ranks, such as "fantasy points allowed per game to tight ends". */
    public static String stat(RankedStat stat, Position position) {
        return stat == DefenseStat.POINTS_ALLOWED || stat == ScheduleStat.REMAINING_SCHEDULE
                ? "%s to %s".formatted(stat.label(), position.plural())
                : stat.label();
    }

    /**
     * Returns a value as the stat is quoted: a whole percentage, a whole
     * count, two decimal places for a rating, or one decimal place. A
     * team stat carries its sign, such as "+4.2%".
     */
    public static String value(RankedStat stat, double value) {
        if (stat instanceof OffenseStat) {
            return String.format(Locale.ROOT, "%+.1f%%", value);
        }
        if (stat.percentage()) {
            return percent(value);
        }
        PlayerStat.Figure figure = stat instanceof PlayerStat player ? player.figure()
                : PlayerStat.Figure.AVERAGE;
        return switch (figure) {
            case TOTAL -> String.format(Locale.ROOT, "%.0f", value);
            case RATING -> String.format(Locale.ROOT, "%.2f", value);
            case AVERAGE, SHARE -> String.format(Locale.ROOT, "%.1f", value);
        };
    }

    /** Returns a share from 0 to 1 as a whole percentage, such as "24%". */
    public static String percent(double share) {
        return String.format(Locale.ROOT, "%.0f%%", share * 100);
    }

    /** Returns a rate with what it is out of, such as "24% of 41 dropbacks", or "unknown". */
    public static String rate(Rate rate, String pluralUnit) {
        return rate.value().isEmpty() ? "unknown"
                : "%s of %s".formatted(percent(rate.value().getAsDouble()),
                        count(rate.of(), pluralUnit));
    }

    /**
     * Returns a team's figure with its sample and rank, such as "19% on 525
     * dropbacks, 🔴 2nd of 32". A defense's rank takes its matchup dot and an
     * offense's takes none.
     */
    static String standing(Ranking ranking, Ranking.Placement placement) {
        boolean matchup = ranking.stat() instanceof TeamStat team
                && team.side() == TeamStat.Side.DEFENSE;
        return "%s on %s, %s%s of %d".formatted(value(ranking.stat(), placement.value()),
                count(placement.sample(), ranking.stat().sampleUnit()),
                matchup ? ranking.dot(placement).emoji() + " " : "",
                Ordinal.of(placement.rank()), ranking.population().size());
    }

    /** Returns a count with its unit, singular for one: "1 game", "41 dropbacks". */
    public static String count(int sample, String pluralUnit) {
        return "%d %s".formatted(sample, sample == 1 ? singular(pluralUnit) : pluralUnit);
    }

    /** Returns a plural unit or label for one of it: "carry" for "carries", "game" for "games". */
    public static String singular(String plural) {
        if (plural.endsWith("ies")) {
            return plural.substring(0, plural.length() - 3) + "y";
        }
        return plural.endsWith("s") ? plural.substring(0, plural.length() - 1) : plural;
    }

    /** Returns a span of weeks in words: "weeks 15 to 18", or "week 3" for one. */
    public static String weeks(WeekSpan span) {
        return span.first() == span.last() ? "week %d".formatted(span.first())
                : "weeks %d to %d".formatted(span.first(), span.last());
    }

    /** Returns the weeks a ranking covers, such as "weeks 1 to 4 of 2026". */
    public static String weeks(Ranking.Weeks weeks) {
        String span = weeks(new WeekSpan(weeks.firstWeek(), weeks.lastWeek()));
        return weeks.priorSeasonFinal()
                ? "%s of %s, last season's final figures".formatted(span, weeks.season())
                : "%s of %s".formatted(span, weeks.season());
    }

    /** Returns which way rank 1 runs, in the analyst's convention. */
    public static String rankMeaning(RankedStat stat, Position position) {
        if (stat instanceof ScheduleStat) {
            return "1st is the hardest remaining schedule for %s, the one whose opponents "
                    .formatted(position.plural())
                    + "allow the fewest fantasy points; the last is the easiest";
        }
        if (stat instanceof OffenseStat) {
            return "1st is the most pass-heavy offense, the one furthest above its expected pass "
                    + "rate; a pass-heavy offense is %s news for %s; %s".formatted(
                            position == Position.RB ? "bad" : "good", position.plural(),
                            OffenseStat.NEUTRAL_PLAYS);
        }
        if (stat instanceof TeamStat team) {
            return "1st is the %s, the one with the %s figure".formatted(
                    team.side() == TeamStat.Side.OFFENSE ? "best offense"
                            : "toughest defense to face",
                    team.highestRanksFirst() ? "highest" : "lowest");
        }
        if (stat instanceof DefenseStat) {
            return "1st is the toughest defense for %s to face, the one with the %s %s; "
                    .formatted(position.plural(), stat.highestRanksFirst() ? "highest" : "lowest",
                            stat.label())
                    + "the last is the easiest";
        }
        return "1st is the highest %s; a higher value is %s for his fantasy output".formatted(
                stat.label(), stat.direction() == Direction.HIGHER_IS_BETTER ? "better" : "worse");
    }

    /**
     * Returns what a rank means for the fantasy player, in words and never
     * as a colour. A defense or remaining schedule reads as how tough it
     * is, in the word that goes with its {@link Dot#matchup} dot, such as
     * "a tough matchup for tight ends"; a player's own stat reads as good
     * or bad news for his fantasy output.
     */
    public static String matchup(Ranking ranking, Ranking.Placement placement) {
        return switch (ranking.stat()) {
            case DefenseStat _ -> "%s matchup for %s".formatted(
                    toughness(placement.rank()), ranking.position().plural());
            case ScheduleStat _ -> "%s remaining schedule for %s".formatted(
                    toughness(placement.rank()), ranking.position().plural());
            case OffenseStat _ -> switch (ranking.tone(placement)) {
                case BAD -> "bad news for " + ranking.position().plural();
                case GOOD -> "good news for " + ranking.position().plural();
                case NEUTRAL -> "the middle of the league";
            };
            case TeamStat team when team.side() == TeamStat.Side.DEFENSE ->
                "%s matchup for an offense".formatted(toughness(placement.rank()));
            case TeamStat _ -> switch (ranking.tone(placement)) {
                case BAD -> "bad news for that offense";
                case GOOD -> "good news for that offense";
                case NEUTRAL -> "the middle of the league";
            };
            case PlayerStat _ -> switch (ranking.tone(placement)) {
                case BAD -> "bad news for his fantasy output";
                case GOOD -> "good news for his fantasy output";
                case NEUTRAL -> "the middle of his position";
            };
        };
    }

    /**
     * Returns a defense's, remaining schedule's or offense's rank as every
     * message shows it, such as "🔴 <b>1st</b> against WRs", "🟢 <b>27th</b>
     * hardest remaining schedule for WRs" or "🟢 <b>4th</b> most pass-heavy
     * offense". Empty for a player's own stat, whose rank reads as
     * {@link #placed}.
     */
    public static Optional<String> matchupLine(Ranking ranking, Ranking.Placement placement) {
        String rank = "%s <b>%s</b>".formatted(Dot.matchup(placement.rank()).emoji(),
                Ordinal.of(placement.rank()));
        return switch (ranking.stat()) {
            case DefenseStat _ -> Optional.of("%s against %s".formatted(rank,
                    group(Set.of(ranking.position()))));
            case ScheduleStat _ -> Optional.of("%s hardest remaining schedule for %s"
                    .formatted(rank, group(Set.of(ranking.position()))));
            case OffenseStat _ -> Optional.of("%s <b>%s</b> most pass-heavy offense".formatted(
                    ranking.dot(placement).emoji(), Ordinal.of(placement.rank())));
            case TeamStat _ -> Optional.of(line(ranking, placement));
            case PlayerStat _ -> Optional.empty();
        };
    }

    private static String toughness(int rank) {
        String word = Dot.matchupWord(rank);
        return (word.equals("easy") || word.equals("OK") ? "an " : "a ") + word;
    }

    /**
     * Returns a player's rank as it is quoted, such as "2nd in target
     * share", with the sample beside it for a per-attempt stat, such as
     * "1st in yards before contact per carry, on 2 carries".
     */
    public static String placed(PlayerStat stat, Ranking.Placement placement) {
        String placed = "%s in %s".formatted(Ordinal.of(placement.rank()), stat.label());
        return stat.perAttempt()
                ? "%s, on %s".formatted(placed, count(placement.sample(), stat.sampleUnit()))
                : placed;
    }

    /**
     * Returns a player's rank among every position, such as "3rd of 145
     * players in targets per game, as a running back", sample included
     * for a per-attempt stat.
     *
     * @param all the ranking across every position the placement is from
     * @param position the position he plays
     */
    public static String overall(Ranking all, Ranking.Placement placement, Position position) {
        String overall = "%s of %d players in %s, as a %s".formatted(Ordinal.of(placement.rank()),
                all.population().size(), all.stat().label(), singular(position));
        return all.stat() instanceof PlayerStat player && player.perAttempt()
                ? "%s, on %s".formatted(overall, count(placement.sample(), player.sampleUnit()))
                : overall;
    }

    /**
     * Returns a rank as the line a ranks answer shows, coloured by
     * {@link Ranking#dot}: "🟢 Carries per game: <b>4th</b> of 79 (18.6)". A
     * per-attempt stat and a team's rank add the sample: "(5.1, on 40
     * carries)".
     */
    public static String line(Ranking ranking, Ranking.Placement placement) {
        String value = value(ranking.stat(), placement.value());
        String figure = ranking.stat() instanceof PlayerStat player && !player.perAttempt()
                ? value
                : "%s, on %s".formatted(value,
                        count(placement.sample(), ranking.stat().sampleUnit()));
        String label = ranking.stat().label();
        return "%s %s: <b>%s</b> of %d (%s)".formatted(ranking.dot(placement).emoji(),
                label.substring(0, 1).toUpperCase(Locale.ROOT) + label.substring(1),
                Ordinal.of(placement.rank()), ranking.population().size(), figure);
    }

    /**
     * Returns the line above a player's {@link #line ranks}, naming who
     * he is ranked among and over which weeks: "Bucky Irving's season
     * ranks among RBs (weeks 1–10)".
     */
    public static String header(String name, Position position, Ranking.Weeks weeks) {
        return header(name, group(Set.of(position)), weeks);
    }

    /** Returns the heading for either a positional or cross-position rank. */
    public static String header(String name, String group, Ranking.Weeks weeks) {
        String span = weeks.firstWeek() == weeks.lastWeek()
                ? "week %d".formatted(weeks.firstWeek())
                : "weeks %d–%d".formatted(weeks.firstWeek(), weeks.lastWeek());
        String season = weeks.priorSeasonFinal() ? "last-season" : "season";
        return "%s's %s ranks among %s (%s)".formatted(name, season, group, span);
    }

    /** Names exactly the positions in a chat ranking. */
    public static String group(Set<Position> positions) {
        if (positions.size() == Position.values().length) {
            return "all skill positions";
        }
        List<String> labels = positions.stream().sorted()
                .map(position -> position.name() + "s").toList();
        if (labels.size() == 1) {
            return labels.getFirst();
        }
        String first = String.join(", ", labels.subList(0, labels.size() - 1));
        return first + " and " + labels.getLast();
    }

    /** Returns one player of the position in words, such as "running back". */
    public static String singular(Position position) {
        return position.plural().substring(0, position.plural().length() - 1);
    }

    /** Returns the stat's name as an id fragment, such as "points-allowed". */
    static String slug(Enum<?> stat) {
        return stat.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
