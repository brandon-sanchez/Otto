package otto.ask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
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

/**
 * How one NFL team plays, over the season and its last few weeks, from
 * the play-by-play and FTN's charting of it: what an offense likes to
 * run, and how a defense blitzes and loads the box. Code writes every
 * line, so the answer goes to the chat as it is.
 */
@Component
class TeamTendencies {

    private static final String NOTHING_CHARTED = "FTN has not charted a game for %s this season "
            + "that Otto has stored, and its charting covers this season only";

    private final MatchupSourcesFactory sources;

    TeamTendencies(MatchupSourcesFactory sources) {
        this.sources = sources;
    }

    enum Topic {
        /** How often an offense uses motion, play action, run-pass options and each formation. */
        PLAY_CALLING,
        /** How often a defense blitzes, how many it rushes and how often it loads the box. */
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
        WeekSpan recent = opened.recentWeeks().orElse(WeekSpan.SEASON);
        Subject subject = new Subject(code.get(), opened, season.get(),
                opened.plays(recent).orElseThrow(), recent);
        return switch (asked.get()) {
            case PLAY_CALLING -> playCalling(subject);
            case DEFENSIVE_FRONT -> defensiveFront(subject);
        };
    }

    private record Subject(String team, MatchupSources sources, LeaguePlays season,
            LeaguePlays latest, WeekSpan latestWeeks) {

        TeamPlays offense() {
            return season.offenses().get(team);
        }

        TeamPlays defense() {
            return season.defenses().get(team);
        }

        boolean hasEarlierWeeks() {
            return season.weeks().firstWeek() < latestWeeks.first();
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
        TeamPlays latest = subject.latest().offenses().get(subject.team());
        if (subject.hasEarlierWeeks() && latest != null && latest.motion().of() > 0) {
            lines.add("");
            lines.add("%s: motion %s, shotgun %s, play action %s".formatted(
                    lastWeeks(subject), percent(latest.motion()),
                    percent(latest.formation(Formation.SHOTGUN)), percent(latest.playAction())));
        }
        return report(subject, lines, offense);
    }

    private static ToolAnswer<TeamUsage.Report> defensiveFront(Subject subject) {
        TeamPlays defense = subject.defense();
        List<String> lines = new ArrayList<>(List.of(title(subject, "defensive front")));
        subject.sources().rankings().defenses(DefenseStat.BLITZ_RATE, Position.QB)
                .flatMap(ranking -> line(ranking, subject.team())).ifPresent(lines::add);
        for (TeamStat stat : List.of(TeamStat.LOADED_BOX_RATE)) {
            subject.sources().rankings().teams(stat)
                    .flatMap(ranking -> line(ranking, subject.team())).ifPresent(lines::add);
        }
        if (lines.size() == 1) {
            return ToolAnswer.unavailable(NOTHING_CHARTED.formatted(subject.team()));
        }
        lines.add("");
        defense.passRushers().ifPresent(rushers -> lines.add(
                "Pass rushers per dropback: <b>%s</b> (league %s)".formatted(decimal(rushers),
                        decimal(subject.season().league().passRushers()))));
        if (subject.hasEarlierWeeks()) {
            subject.sources().blitzRates(subject.latestWeeks())
                    .flatMap(rates -> rates.defense(subject.team()))
                    .map(blitz -> new Rate(blitz.blitzedDropbacks(), blitz.dropbacks()))
                    .ifPresent(blitz -> lines.add("%s: blitzed on %s".formatted(
                            lastWeeks(subject), RankWords.rate(blitz, "dropbacks"))));
        }
        lines.add("1st is the toughest defense to face.");
        return report(subject, lines, defense);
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

    private static String lastWeeks(Subject subject) {
        return "Weeks %d to %d".formatted(subject.latestWeeks().first(),
                subject.latestWeeks().last());
    }

    private static ToolAnswer<TeamUsage.Report> report(Subject subject, List<String> lines,
            TeamPlays plays) {
        Rate charted = plays.gamesCharted();
        if (charted.count() < charted.of()) {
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
