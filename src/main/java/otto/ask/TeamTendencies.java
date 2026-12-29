package otto.ask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.matchup.DefenseStat;
import otto.matchup.LeaguePlays;
import otto.matchup.MatchupSources;
import otto.matchup.MatchupSourcesFactory;
import otto.matchup.Position;
import otto.matchup.RankWords;
import otto.matchup.Ranking;
import otto.matchup.Rate;
import otto.matchup.TeamNames;
import otto.matchup.TeamPlays;
import otto.matchup.TeamStat;
import otto.matchup.WeekSpan;
import otto.nflverse.FtnCharting.Formation;
import otto.nflverse.PlayByPlay.RunSide;

/**
 * How one NFL team plays, over the season and its last few weeks, from the
 * play-by-play and FTN's charting of it. Code writes every line, so the answer
 * goes to the chat as it is.
 */
@Component
class TeamTendencies {

    private static final String NOTHING_CHARTED = "FTN has not charted a game for %s this season "
            + "that Otto has stored, and its charting covers this season only";

    private static final String NO_LINE_PLAY = "no stored play shows who won the line of "
            + "scrimmage in %s's games yet";

    private static final String LINE_YARDS_MEANING = "Line yards credit the blocking with a "
            + "run's first 4 yards and half of the next 6.";

    private final MatchupSourcesFactory sources;

    TeamTendencies(MatchupSourcesFactory sources) {
        this.sources = sources;
    }

    enum Topic {
        /** How often an offense uses motion, play action, run-pass options and each formation. */
        PLAY_CALLING,
        /** How well an offensive line protects the quarterback and blocks for the run. */
        OFFENSIVE_LINE,
        /** How a defense blitzes, rushes the passer, loads the box and stops the run. */
        DEFENSIVE_FRONT;

        static Optional<Topic> parse(String words) {
            String name = words.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", "_");
            return List.of(values()).stream().filter(topic -> topic.name().equals(name))
                    .findFirst();
        }
    }

    /**
     * Returns one team's tendencies as a table for the chat, or why it cannot:
     * the team or topic is unreadable, or no stored play shows it.
     *
     * @param team the team as the user wrote it, such as "Vikings" or "MIN"
     * @param topic a {@link Topic}'s name, in any case
     */
    ToolAnswer<TeamUsage.Report> answer(String team, String topic) {
        Optional<Topic> asked = Topic.parse(topic);
        if (asked.isEmpty()) {
            return ToolAnswer.unavailable("\"%s\" is not a topic; use %s".formatted(topic,
                    String.join(" or ", List.of(Topic.values()).stream()
                            .map(each -> each.name().toLowerCase(Locale.ROOT)).toList())));
        }
        Optional<String> code = TeamNames.resolve(team);
        if (code.isEmpty()) {
            return ToolAnswer.unavailable(("\"%s\" names no single NFL team; use a nickname "
                    + "such as Chargers or a code such as LAC").formatted(team));
        }
        MatchupSources opened = sources.open();
        Optional<LeaguePlays> season = opened.plays(WeekSpan.SEASON);
        if (season.isEmpty() || !season.get().offenses().containsKey(code.get())) {
            return ToolAnswer.unavailable("no play-by-play is stored for %s yet"
                    .formatted(code.get()));
        }
        Subject subject = new Subject(code.get(), opened, season.get());
        return switch (asked.get()) {
            case PLAY_CALLING -> playCalling(subject);
            case OFFENSIVE_LINE -> offensiveLine(subject);
            case DEFENSIVE_FRONT -> defensiveFront(subject);
        };
    }

    private record Subject(String team, MatchupSources sources, LeaguePlays season) {

        TeamPlays offense() {
            return season.offenses().get(team);
        }

        TeamPlays defense() {
            return season.defenses().get(team);
        }

        Optional<String> lately(TeamStat.Side side, BiFunction<TeamPlays, WeekSpan, String> say) {
            return sources.recentWeeks().flatMap(weeks -> sources.plays(weeks)
                    .map(plays -> plays.side(side).get(team))
                    .map(plays -> "Weeks %d to %d: %s".formatted(weeks.first(), weeks.last(),
                            say.apply(plays, weeks))));
        }
    }

    private static ToolAnswer<TeamUsage.Report> playCalling(Subject subject) {
        TeamPlays offense = subject.offense();
        if (offense.motion().of() == 0) {
            return ToolAnswer.unavailable(NOTHING_CHARTED.formatted(subject.team()));
        }
        List<String> lines = new ArrayList<>(List.of(title(subject, "play calling")));
        TeamPlays league = subject.season().league();
        lines.add(tendency("Motion", offense, league, TeamPlays::motion, "plays"));
        lines.add(tendency("Shotgun", offense, league,
                plays -> plays.formation(Formation.SHOTGUN), "plays"));
        lines.add(tendency("Under center", offense, league,
                plays -> plays.formation(Formation.UNDER_CENTER), "plays"));
        lines.add(tendency("Pistol", offense, league,
                plays -> plays.formation(Formation.PISTOL), "plays"));
        lines.add(tendency("Run-pass options", offense, league, TeamPlays::runPassOptions,
                "plays"));
        lines.add(tendency("No huddle", offense, league, TeamPlays::noHuddle, "plays"));
        lines.add(tendency("Play action", offense, league, TeamPlays::playAction, "dropbacks"));
        lines.add(tendency("Screens", offense, league, TeamPlays::screens, "dropbacks"));
        subject.lately(TeamStat.Side.OFFENSE, (latest, _) -> "motion %s, shotgun %s, play action %s"
                .formatted(percent(latest.motion()), percent(latest.formation(Formation.SHOTGUN)),
                        percent(latest.playAction())))
                .ifPresent(line -> lines.addAll(List.of("", line)));
        return report(subject, lines, offense);
    }

    private static ToolAnswer<TeamUsage.Report> offensiveLine(Subject subject) {
        TeamPlays offense = subject.offense();
        List<String> lines = ranked(subject, "offensive line",
                List.of(TeamStat.SACK_RATE_ALLOWED, TeamStat.HIT_OR_SACK_RATE_ALLOWED,
                        TeamStat.STUFF_RATE_ALLOWED, TeamStat.LINE_YARDS));
        if (lines.size() == 1) {
            return ToolAnswer.unavailable(NO_LINE_PLAY.formatted(subject.team()));
        }
        TeamPlays league = subject.season().league();
        lines.add("");
        if (offense.hitOrSackedByFourOrFewer().of() > 0) {
            lines.add(tendency("Hit or sacked by four rushers or fewer", offense, league,
                    TeamPlays::hitOrSackedByFourOrFewer, "dropbacks"));
        }
        lines.add("Line yards by side: left <b>%s</b>, middle <b>%s</b>, right <b>%s</b>"
                .formatted(decimal(offense.lineYards(RunSide.LEFT)),
                        decimal(offense.lineYards(RunSide.MIDDLE)),
                        decimal(offense.lineYards(RunSide.RIGHT))));
        subject.lately(TeamStat.Side.OFFENSE, (latest, _) -> lineOfScrimmage(latest,
                latest.lineSacks())).ifPresent(lines::add);
        lines.add("1st is the best line. " + LINE_YARDS_MEANING);
        int blamed = offense.quarterbackFaultSacks();
        if (blamed > 0) {
            lines.add("The sack rate leaves out %s charted as the quarterback's fault."
                    .formatted(RankWords.count(blamed, "sacks")));
        }
        return report(subject, lines, offense);
    }

    private static ToolAnswer<TeamUsage.Report> defensiveFront(Subject subject) {
        TeamPlays defense = subject.defense();
        List<String> lines = ranked(subject, "defensive front",
                List.of(TeamStat.SACK_RATE, TeamStat.HIT_OR_SACK_RATE, TeamStat.STUFF_RATE,
                        TeamStat.LINE_YARDS_ALLOWED, TeamStat.LOADED_BOX_RATE));
        subject.sources().rankings().defenses(DefenseStat.BLITZ_RATE, Position.QB)
                .flatMap(ranking -> line(ranking, subject.team()))
                .ifPresent(blitz -> lines.add(1, blitz));
        if (lines.size() == 1) {
            return ToolAnswer.unavailable(NO_LINE_PLAY.formatted(subject.team()));
        }
        lines.add("");
        defense.passRushers().ifPresent(rushers -> lines.add(
                "Pass rushers per dropback: <b>%s</b> (league %s)".formatted(decimal(rushers),
                        decimal(subject.season().league().passRushers()))));
        subject.lately(TeamStat.Side.DEFENSE, (latest, weeks) -> subject.sources()
                .blitzRates(weeks).flatMap(rates -> rates.defense(subject.team()))
                .map(blitz -> new Rate(blitz.blitzedDropbacks(), blitz.dropbacks()))
                .map(blitz -> "blitzed on %s, ".formatted(RankWords.rate(blitz, "dropbacks")))
                .orElse("") + lineOfScrimmage(latest, latest.sacks())).ifPresent(lines::add);
        lines.add("1st is the toughest defense to face. " + LINE_YARDS_MEANING);
        return report(subject, lines, defense);
    }

    private static List<String> ranked(Subject subject, String what, List<TeamStat> stats) {
        List<String> lines = new ArrayList<>(List.of(title(subject, what)));
        for (TeamStat stat : stats) {
            subject.sources().rankings().teams(stat)
                    .flatMap(ranking -> line(ranking, subject.team())).ifPresent(lines::add);
        }
        return lines;
    }

    private static String lineOfScrimmage(TeamPlays plays, Rate sacks) {
        return "sacks %s, hits or sacks %s, runs stuffed %s, line yards %s".formatted(
                percent(sacks), percent(plays.hitOrSacked()), percent(plays.stuffedRuns()),
                decimal(plays.lineYards()));
    }

    private static Optional<String> line(Ranking ranking, String team) {
        return ranking.placement(team).map(placement -> RankWords.line(ranking, placement));
    }

    private static String title(Subject subject, String what) {
        return "<b>%s %s</b> (%s)".formatted(subject.team(), what,
                RankWords.weeks(subject.season().weeks()));
    }

    private static String tendency(String name, TeamPlays team, TeamPlays league,
            Function<TeamPlays, Rate> rate, String unit) {
        Rate theirs = rate.apply(team);
        return "%s: <b>%s</b> of %s (league %s)".formatted(name, percent(theirs),
                RankWords.count(theirs.of(), unit), percent(rate.apply(league)));
    }

    private static ToolAnswer<TeamUsage.Report> report(Subject subject, List<String> lines,
            TeamPlays plays) {
        Rate charted = plays.gamesCharted();
        if (charted.count() == 0) {
            lines.add("Otto has no charting stored for them yet, so box and formation figures "
                    + "are unknown.");
        } else if (charted.count() < charted.of()) {
            lines.add("FTN has charted %d of their %s, so blitz, box and formation figures "
                    .formatted(charted.count(), RankWords.count(charted.of(), "games"))
                    + "leave the rest out.");
        }
        Ranking.Weeks weeks = subject.season().weeks();
        return ToolAnswer.of(new TeamUsage.Report(subject.team(), weeks.season(),
                weeks.priorSeasonFinal(), null,
                IntStream.rangeClosed(weeks.firstWeek(), weeks.lastWeek()).boxed().toList(),
                List.of(), String.join("\n", lines)));
    }

    private static String percent(Rate rate) {
        return rate.value().isEmpty() ? "unknown" : RankWords.percent(rate.value().getAsDouble());
    }

    private static String decimal(OptionalDouble value) {
        return value.isEmpty() ? "unknown" : decimal(value.getAsDouble());
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
