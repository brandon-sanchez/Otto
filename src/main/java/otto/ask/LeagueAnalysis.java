package otto.ask;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;

import otto.advice.ToolAnswer;
import otto.league.LeagueShapes;
import otto.league.LeagueWeek;
import otto.league.PlayoffMath;
import otto.league.Seeding;
import otto.league.TeamDepth;
import otto.league.UserWeek;
import otto.lineup.PositionRanking;
import otto.sleeper.SleeperAdapter;
import otto.snapshot.RosterSnapshot;

/**
 * The deterministic core behind the Ask lane's league tools: the
 * standings, the playoff race, and a league mate's roster.
 *
 * Every number is Java arithmetic over the Snapshot and the league's
 * own scoring. The model reads what this class computes and never
 * counts a win, a seed or a point of its own.
 */
@Component
public class LeagueAnalysis {

    private final LineupPlanner planner;
    private final LeagueShapes shapes;

    public LeagueAnalysis(LineupPlanner planner, LeagueShapes shapes) {
        this.planner = planner;
        this.shapes = shapes;
    }

    /** One line of the standings table. */
    public record TeamStanding(int seed, String manager, String record, String pointsFor,
            String pointsAgainst, boolean yourTeam, boolean inAPlayoffSpot) {
    }

    /**
     * @param yourSeed where the user sits, or null when no roster in the
     *        league belongs to him
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Standings(String league, String week, int playoffTeams,
            List<TeamStanding> teams, Integer yourSeed, List<String> notes) {
    }

    public Standings standings(LeagueWeek league) {
        List<RosterSnapshot> seeded = league.rosters().stream().sorted(Seeding.BY_SEED).toList();
        int playoffTeams = league.league().playoffTeams();

        List<TeamStanding> teams = new ArrayList<>();
        Integer yourSeed = null;
        for (int index = 0; index < seeded.size(); index++) {
            RosterSnapshot roster = seeded.get(index);
            int seed = index + 1;
            if (roster.userRoster()) {
                yourSeed = seed;
            }
            teams.add(new TeamStanding(
                    seed,
                    roster.manager(),
                    record(roster.teamRecord()),
                    points(roster.teamRecord().pointsFor()),
                    points(roster.teamRecord().pointsAgainst()),
                    roster.userRoster(),
                    playoffTeams > 0 && seed <= playoffTeams));
        }

        List<String> notes = new ArrayList<>();
        notes.add("Seeded on wins, with points scored as the tiebreaker");
        if (playoffTeams <= 0) {
            notes.add("The league document does not say how many teams make the playoffs, "
                    + "so I cannot draw the cut line");
        }
        if (yourSeed == null) {
            notes.add("No team in this league is yours, so I have no seed for you");
        }
        return new Standings(
                league.league().name(),
                league.week().weekKey().orElse(null),
                playoffTeams,
                teams,
                yourSeed,
                notes);
    }

    // -- analyze_playoff_race -----------------------------------------------

    /**
     * One team's playoff picture.
     *
     * @param maxWins what this team finishes on if it wins out
     * @param status clinched, eliminated, or still in the hunt
     * @param winsToClinch how many of its remaining games it must win to
     *        be certain of a place; 0 when it is already there, and null
     *        when winning out still would not settle it
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TeamOutlook(int seed, String manager, String record, int maxWins,
            String status, Integer winsToClinch, boolean yourTeam) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlayoffRace(String week, int gamesRemaining, int playoffTeams,
            String yourStatus, Integer yourWinsToClinch, List<TeamOutlook> teams,
            List<String> notes) {
    }

    private static final String CLINCHED = "clinched";
    private static final String ELIMINATED = "eliminated";
    private static final String IN_THE_HUNT = "in the hunt";

    /**
     * The playoff race as {@link PlayoffMath} settles it, never as a
     * simulation.
     */
    public ToolAnswer<PlayoffRace> playoffRace(LeagueWeek league) {
        int playoffTeams = league.league().playoffTeams();
        if (playoffTeams <= 0 || league.lastRegularWeek().isEmpty()) {
            return ToolAnswer.unavailable(
                    "I cannot see how many teams make the playoffs or when the regular season "
                            + "ends, so I cannot work out clinch and elimination conditions");
        }
        int lastWeek = league.lastRegularWeek().getAsInt();
        List<RosterSnapshot> seeded = league.rosters().stream().sorted(Seeding.BY_SEED).toList();

        List<TeamOutlook> outlooks = new ArrayList<>();
        String yourStatus = null;
        Integer yourWinsToClinch = null;
        // The user's own games left is the number he is asking about;
        // with no team of his in the league, the longest run left says
        // how much of the season is still to play.
        int gamesRemaining = seeded.stream()
                .mapToInt(roster -> PlayoffMath.gamesLeft(roster, lastWeek))
                .max()
                .orElse(0);
        for (int index = 0; index < seeded.size(); index++) {
            RosterSnapshot roster = seeded.get(index);
            int remaining = PlayoffMath.gamesLeft(roster, lastWeek);
            String status = status(
                    PlayoffMath.fate(seeded, roster, playoffTeams, lastWeek));
            Integer winsToClinch = PlayoffMath.winsToClinch(seeded, roster, playoffTeams, lastWeek)
                    .orElse(null);
            if (roster.userRoster()) {
                yourStatus = status;
                yourWinsToClinch = winsToClinch;
                gamesRemaining = remaining;
            }
            outlooks.add(new TeamOutlook(index + 1, roster.manager(),
                    record(roster.teamRecord()), roster.teamRecord().wins() + remaining,
                    status, winsToClinch, roster.userRoster()));
        }

        List<String> notes = new ArrayList<>();
        notes.add("%d of %d teams make the playoffs, from week %d".formatted(
                playoffTeams, seeded.size(), league.league().playoffWeekStart()));
        notes.add(gamesRemaining == 1
                ? "One regular season game left"
                : "%d regular season games left".formatted(gamesRemaining));
        notes.add("Clinched and eliminated are certainties: a tie counts as half a win, and "
                + "the points tiebreaker can only decide the places this math leaves open");
        notes.add("This counts every remaining game as winnable by either side. It does not "
                + "read the rest of the schedule, so two teams that still play each other "
                + "are both counted as able to win out");
        if (yourStatus == null) {
            notes.add("No team in this league is yours, so I have no outlook for you");
        }
        return ToolAnswer.of(new PlayoffRace(
                league.week().weekKey().orElse(null),
                gamesRemaining,
                playoffTeams,
                yourStatus,
                yourWinsToClinch,
                outlooks,
                notes));
    }

    private static String status(PlayoffMath.Fate fate) {
        return switch (fate) {
            case IN -> CLINCHED;
            case OUT -> ELIMINATED;
            case OPEN -> IN_THE_HUNT;
        };
    }

    // -- get_team_roster ----------------------------------------------------

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TeamRoster(String manager, String record, String week, int seed,
            String startersProjected, List<LineupPlanner.SlotLine> starters,
            List<LineupPlanner.BenchLine> bench, List<LineupPlanner.BenchLine> reserve,
            List<LineupPlanner.BenchLine> taxi, List<TeamDepth.PositionDepth> positions,
            List<String> strengths, List<String> gaps, List<String> notes) {
    }

    /**
     * One league mate's team: the lineup they have set, and where it is
     * strong or short against replacement level.
     *
     * The same words describe every roster, the user's included, because
     * a trade has two sides and the two must be read the same way.
     */
    public ToolAnswer<TeamRoster> teamRoster(LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        UserWeek team = new UserWeek(league.league(), roster, league.week());
        LineupPlanner.RosterStatus status = planner.rosterStatus(team, now);

        Optional<PositionRanking> ranking = shapes.ranking(league);
        TeamDepth depth = TeamDepth.of(league, shapes.shape(league), ranking, roster);

        List<String> notes = new ArrayList<>();
        if (ranking.isEmpty()) {
            notes.add("I have no weekly projection table or player directory yet, so I can "
                    + "price no replacement level and can only show you their roster");
        }
        return ToolAnswer.of(new TeamRoster(
                roster.manager(),
                record(roster.teamRecord()),
                league.week().weekKey().orElse(null),
                seedOf(league, roster),
                status.startersProjected(),
                status.starters(),
                status.bench(),
                status.reserve(),
                status.taxi(),
                depth.positions(),
                depth.strengths(),
                depth.gaps(),
                notes));
    }

    private static int seedOf(LeagueWeek league, RosterSnapshot roster) {
        List<RosterSnapshot> seeded = league.rosters().stream().sorted(Seeding.BY_SEED).toList();
        for (int index = 0; index < seeded.size(); index++) {
            if (seeded.get(index).rosterId() == roster.rosterId()) {
                return index + 1;
            }
        }
        return 0;
    }

    static String record(SleeperAdapter.TeamRecord teamRecord) {
        return teamRecord.ties() == 0
                ? "%d-%d".formatted(teamRecord.wins(), teamRecord.losses())
                : "%d-%d-%d".formatted(teamRecord.wins(), teamRecord.losses(),
                        teamRecord.ties());
    }

    private static String points(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
