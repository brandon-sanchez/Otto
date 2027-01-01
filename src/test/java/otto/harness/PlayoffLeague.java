package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;

import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * A league with a whole season behind and ahead of it: every week's
 * matchups, scores drawn from a fixed seed, and records that follow from
 * them. Each team starts one quarterback and one running back. The user
 * starts Patrick Mahomes and Derrick Henry, plays Sam in the league's own
 * week, and needs a top 6 finish by week 14. Five other teams usually score
 * well and five badly, which leaves those two in the middle of the race.
 */
public final class PlayoffLeague {

    public static final String HENRY = "3198";
    public static final int USER = 1;
    public static final int SAM = 2;

    private static final int LAST_WEEK = 14;
    private static final int LAST_PROJECTED_WEEK = 18;
    private static final double AVERAGE_SCORE = 110;
    private static final double SCORE_SPREAD = 22;
    private static final double GOOD_TEAM_EDGE = 20;
    private static final double YARDS_A_POINT = 10;
    private static final double RIVAL_POINTS = 20;
    private static final String MAHOMES = "4046";
    private static final List<String> MANAGERS = List.of("SenorMustache", "Sam", "Ana", "Bo",
            "Cy", "Dee", "Eli", "Flo", "Gus", "Hal", "Ida", "Jo");
    private static final List<String> NFL_TEAMS = List.of("ARI", "ATL", "BAL", "BUF", "CAR",
            "CHI", "CIN", "CLE", "DAL", "DEN", "DET", "GB", "HOU", "IND", "JAX", "KC", "LAC",
            "LAR", "LV", "MIA", "MIN", "NE", "NO", "NYG", "NYJ", "PHI", "PIT", "SEA", "SF", "TB",
            "TEN", "WAS");

    private final WireMockServer sleeper;
    private final int week;
    private final int teams;
    private final ObjectNode league;
    private final ObjectNode settings;
    private final ObjectNode state;
    private final ObjectNode players;
    private final double[] projected;
    private final Set<Integer> silentWeeks = new LinkedHashSet<>();
    private double[][] scores;
    private Instant kickoff = Instant.parse("2027-02-01T18:00:00Z");
    private ArrayNode bracket = OttoJson.MAPPER.createArrayNode();
    private final List<String> managers = new ArrayList<>(MANAGERS);
    private int commissionerWins;
    private boolean scoreSetByHand;

    /**
     * Starts in an NFL week with every week before it played.
     *
     * @param luck the seed its scores are drawn from
     */
    public PlayoffLeague(WireMockServer sleeper, int week, long luck) {
        this(sleeper, week, luck, MANAGERS.size());
    }

    public PlayoffLeague(WireMockServer sleeper, int week, long luck, int teams) {
        this.sleeper = sleeper;
        this.week = week;
        this.teams = teams;
        league = (ObjectNode) read("sleeper/league-in-season.json");
        league.put("total_rosters", teams);
        ArrayNode slots = league.putArray("roster_positions");
        List.of("QB", "RB", "BN", "BN", "BN").forEach(slots::add);
        settings = (ObjectNode) league.get("settings");
        settings.put("num_teams", teams);
        state = (ObjectNode) read("sleeper/state-nfl.json");
        state.put("week", week).put("leg", week).put("display_week", week);
        players = (ObjectNode) read("sleeper/players-nfl.json");
        player(HENRY, "Derrick Henry", "RB", "BAL");
        for (int team = SAM; team <= teams; team++) {
            player(quarterback(team), "Quarterback " + team, "QB", NFL_TEAMS.get(team));
            player(runningBack(team), "Runner " + team, "RB", NFL_TEAMS.get(team + 12));
        }
        projected = new double[teams + 1];
        Arrays.fill(projected, RIVAL_POINTS);
        Random random = new Random(luck);
        scores = new double[Math.min(week - 1, LAST_WEEK)][teams];
        for (double[] scored : scores) {
            Arrays.setAll(scored, index -> Math.round(10 * (AVERAGE_SCORE + edge(index + 1)
                    + SCORE_SPREAD * random.nextGaussian())) / 10.0);
        }
    }

    private static double edge(int team) {
        if (team <= SAM) {
            return 0;
        }
        return team % 2 == 1 ? GOOD_TEAM_EDGE : -GOOD_TEAM_EDGE;
    }

    /** Sets the points a team's running back is projected for every week. */
    public PlayoffLeague projecting(int team, double points) {
        projected[team] = points;
        return this;
    }

    /** Sets what a team scored every week so far. */
    public PlayoffLeague scoring(int team, double points) {
        for (double[] scored : scores) {
            scored[team - 1] = points;
        }
        return this;
    }

    public PlayoffLeague setting(String name, int value) {
        settings.put(name, value);
        return this;
    }

    public PlayoffLeague dynasty() {
        return setting("type", 2);
    }

    public PlayoffLeague status(String status) {
        league.put("status", status);
        return this;
    }

    public PlayoffLeague seasonType(String type) {
        state.put("season_type", type);
        return this;
    }

    public PlayoffLeague naming(int team, String manager) {
        managers.set(team - 1, manager);
        return this;
    }

    /** Replaces the last starting slot with one Sleeper calls by this name. */
    public PlayoffLeague withSlot(String slot) {
        ((ArrayNode) league.get("roster_positions")).insert(2, slot);
        return this;
    }

    /** Moves the clock's NFL week on by one, before the standings catch up. */
    public PlayoffLeague withLastWeekUncounted() {
        scores = Arrays.copyOf(scores, scores.length - 1);
        return this;
    }

    /** Leaves every week unplayed, as in a league that starts later than the NFL does. */
    public PlayoffLeague beforeItsFirstGame() {
        scores = new double[0][teams];
        return this;
    }

    /** Hands the user a win the scores don't show. */
    public PlayoffLeague withAResultTheCommissionerChanged() {
        commissionerWins = 1;
        return this;
    }

    /** Has the commissioner enter the user's week 1 score by hand, over the 0 Sleeper has. */
    public PlayoffLeague withAScoreTheCommissionerSet() {
        scoreSetByHand = true;
        return this;
    }

    /** Ends the user's week 1 game in a tie. */
    public PlayoffLeague tyingWeek1() {
        scores[0][USER - 1] = scores[0][opponents(1)[USER - 1]];
        return this;
    }

    public PlayoffLeague injured(String playerId, String designation) {
        ((ObjectNode) players.get(playerId)).put("injury_status", designation);
        return this;
    }

    /** Leaves a week's matchups unanswered. */
    public PlayoffLeague withoutTheScheduleFor(int silentWeek) {
        silentWeeks.add(silentWeek);
        return this;
    }

    public PlayoffLeague kickingOffAt(Instant kickoff) {
        this.kickoff = kickoff;
        return this;
    }

    /**
     * Adds a playoff game.
     *
     * @param place the better place it decides, 0 when it decides none
     * @param away the other team, 0 while an earlier game has to name it
     * @param winner 0 while it is undecided
     */
    public PlayoffLeague playoffGame(int round, int place, int home, int away, int winner) {
        ObjectNode game = bracket.addObject().put("r", round).put("m", bracket.size());
        number(game, "p", place);
        number(game, "t1", home);
        number(game, "t2", away);
        number(game, "w", winner);
        return this;
    }

    /**
     * Adds a playoff game neither team is known for yet.
     *
     * @param place the better place it decides, 0 when it decides none
     * @param result "w" when the winners of two earlier games play it, "l"
     *        when the losers do
     * @param one the first of those games, counted from 1 in the order added
     */
    public PlayoffLeague openPlayoffGame(int round, int place, String result, int one,
            int other) {
        playoffGame(round, place, 0, 0, 0);
        ObjectNode game = (ObjectNode) bracket.get(bracket.size() - 1);
        game.putObject("t1_from").put(result, one);
        game.putObject("t2_from").put(result, other);
        return this;
    }

    /** Stubs every Sleeper answer the playoff odds read. */
    public void stub() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.noNewsByDefault(sleeper);
        body(SleeperStubs.STATE_PATH, state);
        body(SleeperStubs.LEAGUE_PATH, league);
        body(SleeperStubs.ROSTERS_PATH, rosters());
        body(SleeperStubs.USERS_PATH, users());
        body(SleeperStubs.PLAYERS_PATH, players);
        body(SleeperStubs.LEAGUE_PATH + "/winners_bracket", bracket);
        for (int each = 1; each <= LAST_PROJECTED_WEEK; each++) {
            body("/v1/projections/nfl/regular/2026/" + each, projections());
            body("/scores/nfl/regular/2026/" + each, games(each));
            body(SleeperStubs.LEAGUE_PATH + "/transactions/" + each,
                    OttoJson.MAPPER.createArrayNode());
            if (each <= LAST_WEEK && !silentWeeks.contains(each)) {
                body(SleeperStubs.LEAGUE_PATH + "/matchups/" + each, matchups(each));
            }
        }
    }

    public static String runningBack(int team) {
        return team == USER ? HENRY : "91" + (100 + team);
    }

    private static String quarterback(int team) {
        return team == USER ? MAHOMES : "90" + (100 + team);
    }

    private int[] opponents(int inWeek) {
        int seats = teams + teams % 2;
        int round = Math.floorMod(inWeek - Math.min(week, LAST_WEEK), seats - 1);
        int[] order = new int[seats];
        for (int seat = 1; seat < seats; seat++) {
            order[seat] = 1 + Math.floorMod(seat + round, seats - 1);
        }
        int[] opponents = IntStream.range(0, seats).toArray();
        for (int seat = 0; seat < seats / 2; seat++) {
            int one = order[seat];
            int other = order[seats - 1 - seat];
            if (one < teams && other < teams) {
                opponents[one] = other;
                opponents[other] = one;
            }
        }
        return opponents;
    }

    private ArrayNode rosters() {
        ArrayNode rosters = OttoJson.MAPPER.createArrayNode();
        for (int team = 1; team <= teams; team++) {
            ObjectNode roster = rosters.addObject().put("roster_id", team)
                    .put("owner_id", "77700" + team)
                    .put("league_id", "1389748403805650944");
            for (String list : List.of("players", "starters")) {
                roster.putArray(list).add(quarterback(team)).add(runningBack(team));
            }
            roster.putArray("reserve");
            record(roster.putObject("settings"), team);
        }
        return rosters;
    }

    private void record(ObjectNode record, int team) {
        int wins = 0;
        int losses = 0;
        int ties = 0;
        double points = 0;
        for (int played = 0; played < scores.length; played++) {
            int opponent = opponents(played + 1)[team - 1];
            double own = scores[played][team - 1];
            points += own;
            if (opponent != team - 1) {
                int result = Double.compare(own, scores[played][opponent]);
                wins += result > 0 ? 1 : 0;
                losses += result < 0 ? 1 : 0;
                ties += result == 0 ? 1 : 0;
            }
            if (settings.path("league_average_match").asInt() == 1) {
                boolean topHalf = Arrays.stream(scores[played]).filter(score -> score > own)
                        .count() < teams / 2;
                wins += topHalf ? 1 : 0;
                losses += topHalf ? 0 : 1;
            }
        }
        int handed = team == USER ? commissionerWins : 0;
        record.put("wins", wins + handed).put("losses", losses - handed).put("ties", ties)
                .put("fpts", (int) points)
                .put("fpts_decimal", (int) Math.round(100 * (points - (int) points)));
    }

    private ArrayNode users() {
        ArrayNode users = OttoJson.MAPPER.createArrayNode();
        for (int team = 1; team <= teams; team++) {
            users.addObject().put("user_id", "77700" + team)
                    .put("display_name", managers.get(team - 1)).put("is_owner", team == USER);
        }
        return users;
    }

    private ArrayNode matchups(int inWeek) {
        ArrayNode matchups = OttoJson.MAPPER.createArrayNode();
        int[] opponents = opponents(inWeek);
        for (int team = 0; team < teams; team++) {
            ObjectNode matchup = matchups.addObject().put("roster_id", team + 1)
                    .put("points", inWeek <= scores.length ? scores[inWeek - 1][team] : 0.0);
            number(matchup, "matchup_id", opponents[team] == team ? 0
                    : 1 + Math.min(team, opponents[team]));
            matchup.putNull("custom_points");
            if (scoreSetByHand && inWeek == 1 && team == USER - 1) {
                matchup.set("custom_points", matchup.get("points"));
                matchup.put("points", 0.0);
            }
        }
        return matchups;
    }

    private ObjectNode projections() {
        ObjectNode projections = OttoJson.MAPPER.createObjectNode();
        for (int team = 1; team <= teams; team++) {
            projections.putObject(quarterback(team)).put("pass_yd", 250);
            projections.putObject(runningBack(team))
                    .put("rush_yd", YARDS_A_POINT * projected[team]);
        }
        return projections;
    }

    private ArrayNode games(int inWeek) {
        ArrayNode games = OttoJson.MAPPER.createArrayNode();
        List<String> left = new ArrayList<>(NFL_TEAMS);
        while (!left.isEmpty()) {
            String away = left.removeFirst();
            String home = left.removeFirst();
            ObjectNode game = games.addObject().put("status", "pre_game").put("week", inWeek)
                    .put("season", "2026").put("season_type", "regular").put("sport", "nfl")
                    .put("game_id", "2026%02d%s".formatted(inWeek, home))
                    .put("start_time", kickoff.toEpochMilli());
            game.putObject("metadata").put("home_team", home).put("away_team", away);
        }
        return games;
    }

    private void player(String playerId, String name, String position, String team) {
        players.putObject(playerId).put("player_id", playerId).put("full_name", name)
                .put("position", position).put("team", team).put("status", "Active")
                .putNull("injury_status")
                .putArray("fantasy_positions").add(position);
    }

    private static void number(ObjectNode node, String field, int value) {
        if (value == 0) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private void body(String path, JsonNode body) {
        sleeper.stubFor(get(urlEqualTo(path)).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(body.toString())));
    }

    private static JsonNode read(String fixture) {
        try {
            return OttoJson.MAPPER.readTree(Fixtures.read(fixture));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
