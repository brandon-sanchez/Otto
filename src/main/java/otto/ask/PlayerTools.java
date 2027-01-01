package otto.ask;

import java.time.Clock;
import java.util.List;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import otto.advice.RankConvention;
import otto.advice.ToolAnswer;

/**
 * The chat tools for questions about players and NFL teams rather than
 * the user's lineup: news, NFL trades and injuries, ceilings, stats, team
 * usage, league ranks and stat leaders.
 */
@Component
public class PlayerTools {

    private final PlayerAnalysis players;
    private final PlayerCeiling ceilings;
    private final PlayerStatsAnswers playerStats;
    private final TeamUsage teamUsage;
    private final TeamTendencies teamTendencies;
    private final LeagueRankLookup leagueRanks;
    private final RosterMoveAnswers rosterMoves;
    private final InjuryAnswers injuries;
    private final BadWeekAnswers badWeeks;
    private final Clock clock;

    public PlayerTools(PlayerAnalysis players, PlayerCeiling ceilings,
            PlayerStatsAnswers playerStats, TeamUsage teamUsage,
            TeamTendencies teamTendencies, LeagueRankLookup leagueRanks,
            RosterMoveAnswers rosterMoves, InjuryAnswers injuries, BadWeekAnswers badWeeks,
            Clock clock) {
        this.players = players;
        this.ceilings = ceilings;
        this.playerStats = playerStats;
        this.teamUsage = teamUsage;
        this.teamTendencies = teamTendencies;
        this.leagueRanks = leagueRanks;
        this.rosterMoves = rosterMoves;
        this.injuries = injuries;
        this.badWeeks = badWeeks;
        this.clock = clock;
    }

    @LeagueNeed(LeagueNeed.When.NEVER)
    @Tool(name = "get_player_news", description = """
            The latest news on one player, newest first, with the
            headline, the report and the analysis behind it. This one
            always reads live, so call it for anything about what has
            just happened to a player.""")
    public ToolAnswer<PlayerAnalysis.PlayerNews> getPlayerNews(
            @ToolParam(description = "The player, by name or Sleeper player id")
            String player) {
        return players.news(player, clock.instant());
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_roster_move", description = """
            What an NFL trade did to a player: his targets, carries and
            fantasy points a game before and after it. Also the numbers
            behind a message Otto sent about an NFL trade or injury, which
            opens with 🔁, ➕ or 🟡. Already written: send its message word for
            word. Call this for "how has he done since the trade?", "did
            the trade hurt him?", and for "why?" right after such a
            message. This is about trades between NFL teams, never trades
            in the user's league.""")
    public ToolAnswer<RosterMoveAnswers.Answer> getRosterMove(
            @ToolParam(description = """
                    The player, by name or Sleeper player id. For "why?", the
                    player who was traded or hurt, not the one to pick up.""")
            String player,
            @ToolParam(required = false, description = """
                    true when the user asks why, after Otto's message or after
                    your own answer about the trade.""")
            Boolean why, ToolContext context) {
        return CheckedAnswers.of(context).offer(
                rosterMoves.answer(player, Boolean.TRUE.equals(why), clock.instant()),
                RosterMoveAnswers.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_injury_outlook", description = """
            What one hurt player's injury means for the user: how likely a
            Questionable player is to play and who can replace him, or, for
            a player who is out, when he may be back and whether to hold,
            drop or stash him. Already written: send its message word for
            word. Call this for "will he play?", "should I drop him?",
            "should I hold on to him?", "is he worth stashing?" and "how
            long is he out?" about a hurt player, and for "why?" after an
            answer that said a player is Questionable or out. To trade for
            a hurt player, use judge_injured_player.""")
    public ToolAnswer<InjuryAnswers.Answer> getInjuryOutlook(
            @ToolParam(description = "The hurt player, by name or Sleeper player id")
            String player,
            @ToolParam(required = false, description = """
                    true when the user asks why, after an answer about this
                    player's injury.""")
            Boolean why, ToolContext context) {
        return CheckedAnswers.of(context).offer(
                injuries.answer(player, Boolean.TRUE.equals(why), clock.instant()),
                InjuryAnswers.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "explain_bad_week", description = """
            Why one player had a bad week: he dropped passes, the passes
            couldn't be caught, he didn't get the ball, or none of those,
            and what to do about it. Already written: send its message
            word for word. Call this for "why was he bad last week?",
            "what happened with him in week 15?", "was that on him?" and
            "should I worry about him?" after a bad game, and for "why?" or
            "more" after such an answer. For his numbers alone, use
            get_player_stats. For a hurt player, use get_injury_outlook.""")
    public ToolAnswer<BadWeekAnswers.Answer> explainBadWeek(
            @ToolParam(description = "The player, by name or Sleeper player id")
            String player,
            @ToolParam(required = false, description = """
                    The NFL week by its number, when the user names one or for
                    "why?" about a week you just explained. Omit for last week.""")
            Integer week,
            @ToolParam(required = false, description = """
                    true when the user asks why, or for more, after an answer about
                    this player's bad week.""")
            Boolean why, ToolContext context) {
        return switch (StatsSpan.parse(week, null, null)) {
            case StatsSpan.Parsed.Rejected rejected -> ToolAnswer.unavailable(rejected.reason());
            case StatsSpan.Parsed.Ok parsed -> CheckedAnswers.of(context).offer(
                    badWeeks.answer(player, parsed.span(), Boolean.TRUE.equals(why),
                            clock.instant()), BadWeekAnswers.Answer::message);
        };
    }

    @LeagueNeed(LeagueNeed.When.ALWAYS)
    @Tool(name = "get_player_ceiling", description = """
            How high one player can score in a big week and how low a bad
            week usually goes: his chance of a boom week, the range most
            of his weeks land in, and his past boom weeks as history,
            already written and checked. Send its message word for word.
            Call this for "what's his ceiling", "is he boom or bust",
            "what's his floor" and "how high can he go".""")
    public ToolAnswer<PlayerCeiling.Answer> getPlayerCeiling(
            @ToolParam(description = "The player, by name or Sleeper player id")
            String player, ToolContext context) {
        CheckedAnswers checked = CheckedAnswers.of(context);
        return checked.offer(ceilings.explain(player, clock.instant(), checked.delivery()),
                PlayerCeiling.Answer::message);
    }

    @LeagueNeed(LeagueNeed.When.FANTASY_POINTS_ASKED)
    @Tool(name = "get_player_stats", description = """
            One player's usage and advanced stats for one week, his team's
            last few games or the season so far: snaps and snap share,
            targets and target share, carries and carry share, air yards,
            air-yards share and WOPR, red-zone, end-zone and first-read
            targets, average depth of target (aDOT), explosive plays,
            his share of third-down, two-minute and goal-line work,
            play-action targets, under-center carries, yards a carry
            against loaded boxes, expected fantasy points against actual,
            estimated routes run, targets per route (TPRR) and yards per
            route (YPRR), his team's estimated personnel groupings (11,
            12, 21) and whether he stays on the field for them, his Next
            Gen Stats, a quarterback's EPA per dropback and completion
            percentage over expected, his fantasy points in the user's league
            scoring with his rank at his position when fantasyPoints is
            set, each with its sample and his season rank at his position,
            already written
            and fact-checked. Send its message word for word. Otto stores
            all of these, so call this before ever saying a stat is out of
            reach. Give at most one of week, weeksAgo and lastGames, and
            none for the season so far. Call it for "what was his snap %
            last week", "how many targets did he get", "how many points
            did he score last week", "what about the week before" and
            "what advanced stats can you see". Set trend for "how has his
            snap share trended?" and any question about a stat week by
            week or a growing or shrinking role. Use it for player stats
            among one position, multiple positions or all skill players.""")
    public ToolAnswer<PlayerStatsAnswers.Answer> getPlayerStats(
            @ToolParam(description = "The player, by name or Sleeper player id")
            String player,
            @ToolParam(required = false, description = """
                    One NFL week by its number. Use it when the user names a
                    week, or for the week before or after one you already
                    answered about.""")
            Integer week,
            @ToolParam(required = false, description = """
                    One week counted back: 1 for last week, 2 for the week
                    before last.""")
            Integer weeksAgo,
            @ToolParam(required = false, description = """
                    His team's last this many games, for "lately" or "the
                    last three weeks".""")
            Integer lastGames,
            @ToolParam(required = false, description = """
                    What the user asked about, in the user's words, such as "snap
                    percentage" or "advanced stats".""")
            String asked,
            @ToolParam(required = false, description = """
                    true when the user asks about fantasy points: what the
                    player scored, his points per game or where he ranks
                    in points. They come in the user's league scoring.
                    Leave it out for usage and advanced stats.""")
            Boolean fantasyPoints,
            @ToolParam(required = false, description = """
                    Usage rank comparison group explicitly requested by the user.
                    Use an array of QB, RB, WR and/or TE. For all skill positions
                    give all four. Omit when no group is named.""")
            List<String> rankPositions,
            @ToolParam(required = false, description = """
                    The one stat to list week by week with its direction:
                    snap_share, target_share, carry_share or fantasy_points.
                    Routes run aren't published during the season, so use
                    snap_share for them and say so. Give lastGames to change
                    how many weeks it lists. Omit unless the user asks how a
                    stat has trended.""")
            String trend, ToolContext context) {
        CheckedAnswers checked = CheckedAnswers.of(context);
        return switch (StatsSpan.parse(week, weeksAgo, lastGames)) {
            case StatsSpan.Parsed.Rejected rejected -> ToolAnswer.unavailable(rejected.reason());
            case StatsSpan.Parsed.Ok parsed -> checked.offer(trend == null || trend.isBlank()
                    ? playerStats.answer(player, parsed.span(), asked,
                            Boolean.TRUE.equals(fantasyPoints), rankPositions, clock.instant(),
                            checked.delivery())
                    : StatTrend.Stat.parse(trend)
                            .map(stat -> playerStats.trend(player, parsed.span(), stat))
                            .orElseGet(() -> ToolAnswer.unavailable("I can show snap share, "
                                    + "target share, carry share or fantasy points by week, not "
                                    + trend)),
                    PlayerStatsAnswers.Answer::message);
        };
    }

    @LeagueNeed(LeagueNeed.When.NEVER)
    @Tool(name = "get_team_usage", description = """
            One NFL team's usage by position group from nflverse, for a
            specific NFL week when requested or the last four finished games: each player's
            snaps and snap share, targets and target share, carries and
            carry share, the group's share of the team's targets and
            carries, and the team's pass rate over expected (PROE) with its
            league rank. With a topic, how the team plays instead, for the
            season and the last four weeks: its play calling, how good its
            offensive line is, or how its defense blitzes, gets to the
            quarterback and stops the run. Its table is written to fit one
            message; show it as it is. Call this for "Chargers RB usage",
            "Lions targets by position", backfield splits, target shares,
            "how pass-heavy are the Bills?", "how good is the Bears'
            offensive line?", "how often do the Vikings blitz?" and "do the
            Lions use much play action?". For "that week",
            use the exact NFL week established in the conversation. For a snap
            share comparison, request snapShareOnly.""")
    public ToolAnswer<TeamUsage.Report> getTeamUsage(
            @ToolParam(description = """
                    The NFL team as the user wrote it: a nickname, a city
                    or a code, such as Chargers, LA Chargers or LAC.""")
            String team,
            @ToolParam(required = false, description = """
                    QB, RB, WR or TE. Leave it out to compare every
                    group's share of the team's targets and carries.""")
            String position,
            @ToolParam(required = false, description = """
                    Exact NFL week. For "that week" or "the same week",
                    reuse the week number in the previous answer. Leave
                    it out only when no single week is intended.""")
            Integer week,
            @ToolParam(required = false, description = """
                    Weeks back from the last finished NFL week: 1 for
                    last week, 2 for the week before last. Omit when
                    week is known or when no single week is intended.""")
            Integer weeksAgo,
            @ToolParam(required = false, description = """
                    True for a snap share comparison. Omit targets and carries.""")
            Boolean snapShareOnly,
            @ToolParam(required = false, description = """
                    Leave it out for usage. play_calling for an offense's motion,
                    play action, run-pass options, screens and formations.
                    offensive_line for its pass protection and run blocking.
                    defensive_front for a defense's blitzes, sacks, hits,
                    stuffed runs and loaded boxes. A topic takes only the
                    team.""")
            String topic, ToolContext context) {
        if (topic != null && !topic.isBlank() && !topic.trim().equalsIgnoreCase("usage")) {
            return CheckedAnswers.of(context).offer(teamTendencies.answer(team, topic),
                    TeamUsage.Report::table);
        }
        return CheckedAnswers.of(context).offer(teamUsage.forTeam(team, position, week, weeksAgo,
                Boolean.TRUE.equals(snapShareOnly)), TeamUsage.Report::table);
    }

    @LeagueNeed(LeagueNeed.When.RANKED_IN_FANTASY_POINTS)
    @Tool(name = "get_league_rank", description = """
            Where one player ranks among his position, one defense
            against a position, one team's remaining schedule for a
            position, or how pass-heavy one team is, on one stat this season, with the top and bottom
            of the table. """ + RankConvention.DIRECTION + " "
            + RankConvention.TONE + """
             Quote ranks as written, such as 3rd or 5th from the bottom.
            For a player, quote his rank as "quoted" writes it, sample
            included, and name which position he ranks among. Keep a separate
            "askedOverall" comparison explicitly labeled as across skill positions.
            Use get_player_stats for one player's stats across an explicitly named
            group of multiple positions. Call this
            for "where does he
            rank in target share", "best pass rush in the league",
            "toughest run defense", "easiest schedule the rest of the
            way" or "which teams pass the most over expected".""")
    public ToolAnswer<LeagueRankLookup.Answer> getLeagueRank(
            @ToolParam(description = """
                    The stat: for a player, any stat get_stat_leaders
                    lists, such as target_share, air_yards or
                    yards_per_carry; points_allowed,
                    rushing_yards_allowed, blitz_rate, sack_rate, qb_hit_rate, hit_or_sack_rate,
                    stuff_rate, line_yards_allowed or loaded_box_rate for a
                    defense; sack_rate_allowed, qb_hit_rate_allowed,
                    hit_or_sack_rate_allowed, stuff_rate_allowed or
                    line_yards for an offensive line;
                    remaining_schedule for a team's rest of season;
                    pass_rate_over_expected (PROE) for a team's offense.""")
            String stat,
            @ToolParam(description = """
                    QB, RB, WR or TE: the players' position, or the
                    position a defense is ranked against. Any of them for
                    a line, sack, hit, stuff or loaded-box stat.""")
            String position,
            @ToolParam(required = false, description = """
                    The player's full name, or the team for a defense,
                    schedule or offense stat, such as Lions or DET. Leave it out for the
                    table alone.""")
            String who) {
        return leagueRanks.lookup(stat, position, who);
    }

    @LeagueNeed(LeagueNeed.When.NEVER)
    @Tool(name = "get_stat_leaders", description = """
            The league leaders in one player stat, top 10 unless the user names
            a number, at one position or across every position, over the
            season or a span of weeks, each with its sample, already
            written. Send its message word for word. Call this for "top
            10 WRs in air yards", "top 5 RBs in yards per carry" and
            "who leads all players in targets?".""")
    public ToolAnswer<StatLeaders.Answer> getStatLeaders(
            @ToolParam(description = """
                    The stat, such as air_yards, targets, target_share,
                    receiving_yards, yards_per_carry, red_zone_targets,
                    first_read_targets, epa_per_dropback,
                    completion_over_expected, average_depth_of_target
                    for aDOT, explosive_plays_per_game, long_receptions
                    for catches of 20+ yards, explosive_runs and
                    long_runs for runs of 10+ and 20+ yards,
                    third_down_target_share, two_minute_target_share, or
                    inside_ten_ and inside_five_ (goal line) carries and
                    targets.""")
            String stat,
            @ToolParam(required = false, description = """
                    QB, RB, WR or TE, or all for every position. Leave
                    it out for every position.""")
            String position,
            @ToolParam(required = false, description = "How many to list, 10 when the user names none")
            Integer count,
            @ToolParam(required = false, description = """
                    The first week counted, when the user names a span such as
                    "weeks 3 to 6" or "since week 5".""")
            Integer fromWeek,
            @ToolParam(required = false, description = "The last week counted, for a span")
            Integer toWeek, ToolContext context) {
        CheckedAnswers checked = CheckedAnswers.of(context);
        return checked.offer(leagueRanks.leaders(stat, position, count, fromWeek, toWeek),
                StatLeaders.Answer::message);
    }
}
