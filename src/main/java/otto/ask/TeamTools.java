package otto.ask;

import java.time.Clock;
import java.util.OptionalInt;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.habits.HabitService;

/**
 * The chat tools for teams and the league table: standings, the playoff
 * race, the user's playoff odds, a league mate's roster, the user's habits
 * and weaknesses, and every team's direction.
 */
@Component
public class TeamTools {

    private final UserWeekLoader loader;
    private final LeagueAnalysis league;
    private final HabitService habits;
    private final TeamWeaknesses weaknesses;
    private final TeamDirectionAnswers directions;
    private final PlayoffOddsAnswers playoffOdds;
    private final WeekRecapAnswers recaps;
    private final Clock clock;

    public TeamTools(UserWeekLoader loader, LeagueAnalysis league, HabitService habits,
            TeamWeaknesses weaknesses, TeamDirectionAnswers directions,
            PlayoffOddsAnswers playoffOdds, WeekRecapAnswers recaps, Clock clock) {
        this.loader = loader;
        this.league = league;
        this.habits = habits;
        this.weaknesses = weaknesses;
        this.directions = directions;
        this.playoffOdds = playoffOdds;
        this.recaps = recaps;
        this.clock = clock;
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_standings", description = """
            The league table: every team with its record, points for and
            against, in seed order, and where the user sits. Call this
            for standings, seeding and "how am I doing" questions.""")
    public ToolAnswer<LeagueAnalysis.Standings> getStandings() {
        return ToolAnswer.from(loader.leagueWeek(),
                week -> ToolAnswer.of(league.standings(week)));
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "explain_matchup_result", description = """
            Why the user won or lost a week that has been played: the play
            or player that decided it, a touchdown a penalty took back, and
            how their score compares with the other teams. Already written:
            send its message word for word. Call this for "how did I lose
            last week?", "how did I win?" and "what happened in week 9?"
            about their own matchup, for "what was my worst beat this year?",
            and for "why?", "show me more" or "what were the big plays?"
            after such an answer. For one player's bad week, use
            explain_bad_week. For points left on the bench, use
            review_habits.""")
    public ToolAnswer<WeekRecapAnswers.Answer> explainMatchupResult(
            @ToolParam(required = false, description = """
                    The NFL week by its number, when the user names one or for a
                    follow-up about a week you just explained. Omit for last week.""")
            Integer week,
            @ToolParam(required = false, description = """
                    true when the user asks why, or for more, after an answer about
                    how their week went.""")
            Boolean why,
            @ToolParam(required = false, description = """
                    true when the user asks for their worst beat or unluckiest loss
                    of the season, or for more about it. Leave week out.""")
            Boolean worstBeat, ToolContext context) {
        boolean more = Boolean.TRUE.equals(why);
        return CheckedAnswers.of(context).offer(Boolean.TRUE.equals(worstBeat)
                ? recaps.worstBeat(more, clock.instant())
                : recaps.answer(week == null ? OptionalInt.empty() : OptionalInt.of(week), more,
                        clock.instant()), WeekRecapAnswers.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "analyze_playoff_race", description = """
            What each team still needs: who has clinched a playoff place,
            who is out, and how many of their remaining games the user must
            win to be certain of a seed. Call this for "who's clinched?",
            "who's eliminated?" and "how many games do I need to win?". It
            gives no odds: for whether the user makes the playoffs, call
            get_playoff_odds.""")
    public ToolAnswer<LeagueAnalysis.PlayoffRace> analyzePlayoffRace() {
        return ToolAnswer.from(loader.leagueWeek(), league::playoffRace);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_playoff_odds", description = """
            The user's own chance of making the league's playoffs, the one
            game left that matters most, and what to do about it, or how
            the playoffs are going once they start. Already written: send
            its message word for word. Call this for "am I making the
            playoffs?", "what are my playoff odds?", "do I still have a
            shot?", "should I give up on this season?" and "how did my
            season end?", and for "why?" after an answer about the user's
            playoff chances. For the league table, use get_standings. For
            who has clinched or is out, use analyze_playoff_race. For which
            teams are contending or rebuilding, use get_team_directions.""")
    public ToolAnswer<PlayoffOddsAnswers.Answer> getPlayoffOdds(
            @ToolParam(required = false, description = """
                    true when the user asks why, after an answer about their
                    playoff chances.""")
            Boolean why, ToolContext context) {
        return CheckedAnswers.of(context).offer(
                playoffOdds.answer(Boolean.TRUE.equals(why), clock.instant()),
                PlayoffOddsAnswers.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_team_roster", description = """
            Any league mate's team: the lineup they have set with
            projections, their bench, IR and taxi sections, and where they are deep or short
            against replacement level at each position. Call this to size
            up a trade partner or to answer "what does X have".""")
    public ToolAnswer<LeagueAnalysis.TeamRoster> getTeamRoster(
            @ToolParam(description = "The manager, by the name they use in the league")
            String manager) {
        return ToolAnswer.from(loader.leagueWeek(), week -> Managers.named(week, manager,
                roster -> league.teamRoster(week, roster, clock.instant())));
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "review_habits", description = """
            How the user manages their team, measured from their own results
            this season: points left on the bench, how following or
            overriding Otto's start/sit and waiver calls turned out,
            chasing last week's big game, starting Questionable players,
            favouring one NFL team, and their waiver, FAAB and trade
            activity. It reports only the habits that cost the user points.
            Call this only when the user asks about themselves as a manager, for
            "what are my habits", "what mistakes am I making", "how can
            I improve?" and "how do I get better at this", and never
            bring habits up otherwise. Its message is already written and
            fact-checked: send it exactly as it is, adding nothing.""")
    public ToolAnswer<HabitService.Answer.Written> reviewHabits(ToolContext context) {
        return CheckedAnswers.of(context).offer(habitsAnswer(),
                HabitService.Answer.Written::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_team_weaknesses", description = """
            Where the user's team is strong, thin or in surplus, position
            by position against every team in the user's league, bench and depth
            included, with the team's direction, how high its big weeks
            reach and up to three waiver or trade moves, already written
            and fact-checked. Send
            its message word for word. Call this only when the user asks about
            their team or roster, for "what are my team's weaknesses", "how
            can I improve my team" and "where is my roster thin". "How
            can I improve?" with no team or roster named asks about the user
            as a manager: call review_habits for it instead.""")
    public ToolAnswer<TeamWeaknesses.Answer> getTeamWeaknesses(
            @ToolParam(required = false, description = """
                    The league the user named, or the user's words such as "all of
                    them" when the user asks about every league. Leave it out
                    when the user named none.""")
            String league, ToolContext context) {
        CheckedAnswers checked = CheckedAnswers.of(context);
        return checked.offer(weaknesses.answer(league, LeaguePick.of(context), clock.instant(),
                        checked.delivery()),
                TeamWeaknesses.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_team_directions", description = """
            Every team in the user's league labelled contending, in the
            middle or rebuilding, the user's own included, each with a one-line
            reason from its market value, record and points, already
            written and fact-checked. Send its message word for word.
            Call this for "who's contending in my league?", "who is
            rebuilding?" and "who's buying and who's selling?".""")
    public ToolAnswer<TeamDirectionAnswers.Answer> getTeamDirections(ToolContext context) {
        CheckedAnswers checked = CheckedAnswers.of(context);
        return checked.offer(directions.answer(clock.instant(), checked.delivery()),
                TeamDirectionAnswers.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "manage_team_direction", description = """
            The direction the user gives their own team: contending, middle
            or rebuilding. Otto uses the user's choice in place of the label it
            measures until the user changes or clears it. In a dynasty league
            Otto never treats the user as rebuilding until the user says so. Call
            this with set when the user says which way their team is headed,
            such as "we're rebuilding" or "yes, I'm rebuilding", and
            with clear when the user asks Otto to judge it again itself.""")
    public ToolAnswer<TeamDirectionAnswers.Changed> manageTeamDirection(
            @ToolParam(description = "set or clear")
            String action,
            @ToolParam(required = false, description = """
                    contending, middle or rebuilding. Needed to set.""")
            String direction) {
        return ToolAnswer.from(loader.league(),
                league -> directions.change(league, action, direction));
    }

    private ToolAnswer<HabitService.Answer.Written> habitsAnswer() {
        return ToolAnswer.from(loader.leagueWeek(), week -> switch (habits.answer(
                week.league(), week.snapshot(), week.week(), clock.instant())) {
            case HabitService.Answer.Written written -> ToolAnswer.of(written);
            case HabitService.Answer.Unavailable none -> ToolAnswer.unavailable(none.reason());
        });
    }
}
