package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;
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
 * A 12-team league late in the 2026 season, beside nflverse's recorded games for
 * the players a scenario asks about. The league's scores for every player are
 * what he really did, in the league's own scoring. A game that isn't over yet
 * at {@code now} is missing from every source, as it would be.
 */
public final class PlayedSeason {

    private static final int USER = 0;
    private static final int RIVAL = 1;
    private static final int EVERYONE_ELSE = 2;
    private static final int TEAMS = 12;
    private static final int LAST_WEEK = 18;
    private static final String UNQUOTED_COMMA = ",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)";
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");

    private final WireMockServer sleeper;
    private final WireMockServer nflverse;
    private final int week;
    private final ObjectNode season = (ObjectNode) read("sleeper/played-weeks.json");
    private final ObjectNode league = (ObjectNode) read("sleeper/league-in-season.json");
    private final ArrayNode rosters = (ArrayNode) read("sleeper/rosters.json");
    private final ObjectNode players = (ObjectNode) read("sleeper/players-nfl.json");
    private final ArrayNode users = (ArrayNode) read("sleeper/users.json");
    private final Map<Integer, List<List<String>>> lineups = new HashMap<>();
    private final Map<Integer, List<Double>> otherScores = new HashMap<>();
    private String plays = "nflverse/play-by-play-bad-weeks.csv";
    private final List<String> snaps = new ArrayList<>();
    private final Set<String> uncharted = new HashSet<>();
    private final Map<String, Map.Entry<Integer, String>> trades = new HashMap<>();
    private final Set<String> unfinished = new HashSet<>();
    private final Set<String> unpublished = new HashSet<>();
    private final Map<Integer, Double> setScores = new HashMap<>();
    private final List<String> schedule = new ArrayList<>();

    /** @param week the week Sleeper says it is */
    public PlayedSeason(WireMockServer sleeper, WireMockServer nflverse, int week, Instant now) {
        this.sleeper = sleeper;
        this.nflverse = nflverse;
        this.week = week;
        season.get("players").properties().forEach(entry -> player(entry.getKey(),
                entry.getValue()));
        for (int roster = EVERYONE_ELSE; roster < TEAMS; roster++) {
            ObjectNode team = rosters.addObject().put("roster_id", roster + 1)
                    .put("owner_id", "99900" + roster);
            team.putArray("players");
            team.putArray("starters");
            team.putArray("reserve");
            team.putObject("settings").put("wins", 7).put("losses", 7);
        }
        readSchedule(now);
    }

    public PlayedSeason starting(String player) {
        ((ArrayNode) rosters.get(USER).get("starters")).set(0, id(player));
        return benching(player);
    }

    public PlayedSeason benching(String player) {
        ((ArrayNode) rosters.get(USER).get("players")).add(id(player));
        return this;
    }

    public PlayedSeason injured(String player, String designation) {
        ((ObjectNode) players.get(id(player))).put("injury_status", designation);
        return this;
    }

    /** Moves the player to another team from this week on, in nflverse's stats. */
    public PlayedSeason traded(String player, int from, String team) {
        trades.put(season.get("players").get(id(player)).get("gsis").asText(),
                Map.entry(from, team));
        return this;
    }

    /** FTN lists the game but hasn't judged its passes yet. */
    public PlayedSeason uncharted(String gameId) {
        uncharted.add(gameId);
        return this;
    }

    /** Records how much of a week the player was on the field for. */
    public PlayedSeason snaps(String player, String gameId, int week, double share) {
        JsonNode who = season.get("players").get(id(player));
        snaps.add("%s,%s-%d,,2026,REG,%d,%s,snaps-%s,%s,%s,%s,,%d,%s,0,0,0,0".formatted(gameId,
                who.get("gsis").asText(), week, week, player, id(player),
                who.get("gsis").asText(),
                who.get("position").asText(), who.get("team").asText(),
                Math.round(60 * share), share));
        return this;
    }

    /**
     * Sets the user's lineup against Sam's for one week, slot by slot, in a league
     * with full PPR and nothing extra for a tight end.
     */
    public PlayedSeason against(int week, List<String> yours, List<String> sams) {
        ((ObjectNode) league.get("scoring_settings")).remove("bonus_rec_te");
        ((ObjectNode) users.get(RIVAL)).put("display_name", "Sam");
        plays = "nflverse/play-by-play-recap.csv";
        lineups.put(week, List.of(yours, sams));
        return this;
    }

    /** Sets what the ten teams outside the user's matchup scored in one week. */
    public PlayedSeason others(int week, double... scores) {
        otherScores.put(week, DoubleStream.of(scores).boxed().toList());
        return this;
    }

    /** Adds to what Sleeper scored a starter, as a bonus no single play earns would. */
    public PlayedSeason bonus(int week, String player, double points) {
        ObjectNode scored = (ObjectNode) season.get("points").get(String.valueOf(week));
        scored.put(id(player), scored.path(id(player)).asDouble() + points);
        return this;
    }

    /** nflverse hasn't published a finished game's plays yet. */
    public PlayedSeason withoutPlays(String gameId) {
        unpublished.add(gameId);
        return this;
    }

    /** Adds a player who recorded nothing in nflverse's files. */
    public PlayedSeason player(String playerId, String name, String position, String team) {
        ObjectNode who = ((ObjectNode) season.get("players")).putObject(playerId);
        who.put("name", name).put("position", position).put("team", team)
                .put("gsis", "00-000" + playerId);
        player(playerId, who);
        return this;
    }

    /** The player has a new NFL team since the season's recorded weeks. */
    public PlayedSeason traded(String player, String team) {
        ((ObjectNode) players.get(id(player))).put("team", team);
        return this;
    }

    /** The commissioner replaced what the user's team scored that week. */
    public PlayedSeason commissionerSets(int week, double points) {
        setScores.put(week, points);
        return this;
    }

    /** Sets how long a playoff round is in Sleeper's numbers: 1 for a two-week final, 2 for all. */
    public PlayedSeason playoffRounds(int type, int startWeek) {
        ((ObjectNode) league.get("settings")).put("playoff_round_type", type)
                .put("playoff_week_start", startWeek);
        return this;
    }

    public PlayedSeason named(String manager) {
        ((ObjectNode) users.get(RIVAL)).put("display_name", manager);
        return this;
    }

    /** Stubs every Sleeper and nflverse answer. */
    public void stub() {
        stubSleeper();
        stubNflverse();
    }

    private void stubSleeper() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.noNewsByDefault(sleeper);
        ObjectNode state = (ObjectNode) read("sleeper/state-nfl.json");
        state.put("week", week).put("leg", week).put("display_week", week);
        body(SleeperStubs.STATE_PATH, state);
        body(SleeperStubs.LEAGUE_PATH, league);
        body(SleeperStubs.ROSTERS_PATH, rosters);
        body(SleeperStubs.USERS_PATH, users);
        body(SleeperStubs.PLAYERS_PATH, players);
        body("/v1/projections/nfl/regular/2026/" + week, OttoJson.MAPPER.createObjectNode());
        body("/scores/nfl/regular/2026/" + week, OttoJson.MAPPER.createArrayNode());
        for (int played = 1; played <= LAST_WEEK; played++) {
            body(SleeperStubs.LEAGUE_PATH + "/transactions/" + played,
                    OttoJson.MAPPER.createArrayNode());
            body(SleeperStubs.LEAGUE_PATH + "/matchups/" + played, matchups(played));
        }
    }

    private void stubNflverse() {
        NflverseStubs.healthy(nflverse);
        text(NflverseStubs.PLAYER_IDS_PATH, "gsis_id,sleeper_id,position,pfr_id\n"
                + season.get("players").properties().stream().map(entry -> "%s,%s,%s,NA".formatted(
                        entry.getValue().get("gsis").asText(), entry.getKey(),
                        entry.getValue().get("position").asText()))
                        .collect(Collectors.joining("\n")));
        text(NflverseStubs.SCHEDULE_PATH, String.join("\n", schedule));
        text(NflverseStubs.ROSTERS_2026_PATH, weeklyRosters());
        text(NflverseStubs.STATS_2026_PATH, rows("nflverse/stats-player-week-bad-weeks.csv",
                row -> {
                    boolean played = !unfinished.contains(row.get("week") + row.get("team"));
                    Map.Entry<Integer, String> trade = trades.get(row.get("player_id"));
                    if (trade != null && Integer.parseInt(row.get("week")) >= trade.getKey()) {
                        row.set("team", trade.getValue());
                    }
                    return played;
                }));
        text(NflverseStubs.PBP_2026_PATH, rows(plays,
                row -> !unfinished.contains(row.get("game_id"))
                        && !unpublished.contains(row.get("game_id"))));
        text(NflverseStubs.FTN_2026_PATH, rows("nflverse/ftn-charting-bad-weeks.csv", row -> {
            if (uncharted.contains(row.get("nflverse_game_id"))) {
                List.of("is_catchable_ball", "is_drop", "is_contested_ball")
                        .forEach(judged -> row.set(judged, "FALSE"));
            }
            return !unfinished.contains(row.get("nflverse_game_id"));
        }));
        if (!snaps.isEmpty()) {
            text(NflverseStubs.PLAYERS_PATH, "gsis_id,pfr_id,display_name,position,birth_date,"
                    + "last_season,draft_year,draft_round,draft_pick,draft_team\n" + season.get("players").properties()
                    .stream().map(entry -> "%s,snaps-%s,%s,%s,,2026,,,,".formatted(
                            entry.getValue().get("gsis").asText(), entry.getKey(),
                            entry.getValue().get("name").asText(),
                            entry.getValue().get("position").asText()))
                            .collect(Collectors.joining("\n")));
            text(NflverseStubs.SNAPS_2026_PATH, Fixtures.read("nflverse/snap-counts-2026.csv")
                    .lines().findFirst().orElseThrow() + "\n" + String.join("\n", snaps));
        }
    }

    private String weeklyRosters() {
        return "season,team,position,gsis_id,week,game_type,status_description_abbr\n"
                + season.get("players").properties().stream().map(Map.Entry::getValue)
                        .flatMap(who -> IntStream.rangeClosed(1, week).mapToObj(played ->
                                "2026,%s,%s,%s,%d,REG,A01".formatted(nflverseTeam(who),
                                        who.get("position").asText(), who.get("gsis").asText(),
                                        played)))
                        .collect(Collectors.joining("\n"));
    }

    private ArrayNode matchups(int played) {
        ArrayNode matchups = OttoJson.MAPPER.createArrayNode();
        for (int roster = 0; roster < TEAMS; roster++) {
            JsonNode team = rosters.get(roster);
            ObjectNode line = matchups.addObject().put("roster_id", roster + 1)
                    .put("matchup_id", roster / 2 + 1).put("points", 0);
            started(line, team, played, roster);
            line.putNull("custom_points");
            if (roster == USER && setScores.containsKey(played)) {
                line.put("custom_points", setScores.get(played));
            }
            line.set("players", team.get("players"));
            ObjectNode points = line.putObject("players_points");
            if (roster == EVERYONE_ELSE) {
                season.get("points").path(String.valueOf(played)).properties().stream()
                        .filter(entry -> finished(played, entry.getKey()))
                        .forEach(entry -> points.set(entry.getKey(), entry.getValue()));
            }
        }
        return matchups;
    }

    private void started(ObjectNode line, JsonNode team, int played, int roster) {
        ArrayNode starters = line.putArray("starters");
        ArrayNode points = line.putArray("starters_points");
        if (roster >= EVERYONE_ELSE) {
            starters.add("0");
            points.add(otherScores.getOrDefault(played, Collections.nCopies(TEAMS, 0.0))
                    .get(roster - EVERYONE_ELSE));
        } else if (lineups.containsKey(played)) {
            lineups.get(played).get(roster).forEach(player -> {
                String playerId = id(player);
                starters.add(playerId);
                points.add(scored(played, playerId));
            });
        } else {
            team.get("starters").forEach(starter -> {
                starters.add(starter);
                points.add(0);
            });
        }
    }

    private double scored(int played, String playerId) {
        return finished(played, playerId) ? season.get("points")
                .path(String.valueOf(played)).path(playerId).asDouble() : 0;
    }

    private boolean finished(int played, String playerId) {
        JsonNode who = season.get("players").get(playerId);
        return who == null || !unfinished.contains(played + nflverseTeam(who));
    }

    private static String nflverseTeam(JsonNode player) {
        String team = player.get("team").asText();
        return "LAR".equals(team) ? "LA" : team;
    }

    private void readSchedule(Instant now) {
        schedule.addAll(rows("nflverse/games-played-weeks.csv", row -> {
            Instant kickoff = LocalDate.parse(row.get("gameday"))
                    .atTime(LocalTime.parse(row.get("gametime"))).atZone(EASTERN).toInstant();
            if (kickoff.plusSeconds(4 * 3600).isAfter(now)) {
                unfinished.add(row.get("game_id"));
                unfinished.add(row.get("week") + row.get("home_team"));
                unfinished.add(row.get("week") + row.get("away_team"));
                List.of("result", "home_score", "away_score").forEach(cell -> row.set(cell, ""));
            }
            return true;
        }).lines().toList());
    }

    private void player(String playerId, JsonNode who) {
        players.putObject(playerId).put("player_id", playerId)
                .put("full_name", who.get("name").asText())
                .put("position", who.get("position").asText())
                .put("team", who.get("team").asText()).put("status", "Active")
                .putNull("injury_status")
                .putArray("fantasy_positions").add(who.get("position").asText());
    }

    private String id(String name) {
        if (name.matches("[A-Z]{2,3}|\\d+")) {
            return name;
        }
        return season.get("players").properties().stream()
                .filter(entry -> name.equals(entry.getValue().get("name").asText()))
                .findFirst().orElseThrow().getKey();
    }

    private record Row(List<String> header, String[] cells) {

        String get(String column) {
            return cells[header.indexOf(column)];
        }

        void set(String column, String value) {
            cells[header.indexOf(column)] = value;
        }
    }

    private static String rows(String fixture, Predicate<Row> kept) {
        List<String> lines = Fixtures.read(fixture).lines().toList();
        List<String> header = List.of(lines.getFirst().split(",", -1));
        List<String> rows = new ArrayList<>(List.of(lines.getFirst()));
        lines.stream().skip(1).map(line -> new Row(header, line.split(UNQUOTED_COMMA, -1)))
                .filter(kept).map(row -> String.join(",", row.cells())).forEach(rows::add);
        return String.join("\n", rows);
    }

    private void body(String path, JsonNode body) {
        sleeper.stubFor(get(urlEqualTo(path)).willReturn(aResponse()
                .withHeader("Content-Type", "application/json").withBody(body.toString())));
    }

    private void text(String path, String body) {
        nflverse.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(body)));
    }

    private static JsonNode read(String fixture) {
        try {
            return OttoJson.MAPPER.readTree(Fixtures.read(fixture));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
