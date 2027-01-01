package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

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
    private static final int EVERYONE_ELSE = 2;
    private static final int TEAMS = 12;
    private static final int LAST_WEEK = 18;
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");

    private final WireMockServer sleeper;
    private final WireMockServer nflverse;
    private final int week;
    private final ObjectNode season = (ObjectNode) read("sleeper/played-weeks.json");
    private final ObjectNode league = (ObjectNode) read("sleeper/league-in-season.json");
    private final ArrayNode rosters = (ArrayNode) read("sleeper/rosters.json");
    private final ObjectNode players = (ObjectNode) read("sleeper/players-nfl.json");
    private final List<String> snaps = new ArrayList<>();
    private final Set<String> uncharted = new HashSet<>();
    private final Map<String, Map.Entry<Integer, String>> trades = new HashMap<>();
    private final Set<String> unfinished = new HashSet<>();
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
        text(NflverseStubs.STATS_2026_PATH, rows("nflverse/stats-player-week-bad-weeks.csv",
                row -> {
                    boolean played = !unfinished.contains(row.get("week") + row.get("team"));
                    Map.Entry<Integer, String> trade = trades.get(row.get("player_id"));
                    if (trade != null && Integer.parseInt(row.get("week")) >= trade.getKey()) {
                        row.set("team", trade.getValue());
                    }
                    return played;
                }));
        text(NflverseStubs.PBP_2026_PATH, rows("nflverse/play-by-play-bad-weeks.csv",
                row -> !unfinished.contains(row.get("game_id"))));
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

    private ArrayNode matchups(int played) {
        ArrayNode matchups = OttoJson.MAPPER.createArrayNode();
        for (int roster = 0; roster < TEAMS; roster++) {
            JsonNode team = rosters.get(roster);
            ObjectNode line = matchups.addObject().put("roster_id", roster + 1)
                    .put("matchup_id", roster / 2 + 1).put("points", 0);
            line.set("starters", team.get("starters"));
            ArrayNode started = line.putArray("starters_points");
            team.get("starters").forEach(starter -> started.add(0));
            line.set("players", team.get("players"));
            ObjectNode points = line.putObject("players_points");
            if (roster == EVERYONE_ELSE) {
                season.get("points").path(String.valueOf(played)).properties().stream()
                        .filter(entry -> !unfinished.contains(played + nflverseTeam(
                                season.get("players").get(entry.getKey()))))
                        .forEach(entry -> points.set(entry.getKey(), entry.getValue()));
            }
        }
        return matchups;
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
        lines.stream().skip(1).map(line -> new Row(header, line.split(",", -1)))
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
