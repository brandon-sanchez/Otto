package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;

import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * The healthy league in a later week of the 2026 season, beside nflverse's
 * recorded rows for three real moves: Marvin Harrison Jr. traded from Arizona
 * to Houston on October 12, and Saquon Barkley put on injured reserve on
 * December 23, the day the Eagles signed AJ Dillon. The Jaguars signed J.K.
 * Dobbins on December 7, and he took over Chris Rodriguez Jr.'s carries.
 */
public final class RosterMoveLeague {

    public static final String HARRISON = "11628";
    public static final String BARKLEY = "4866";
    public static final String BIGSBY = "9225";
    public static final String DILLON = "6828";
    public static final String DOBBINS = "6806";
    public static final String RODRIGUEZ = "10219";
    public static final String KAMARA = "4035";
    public static final String WALKER = "8151";
    public static final String WALLACE = "13670";

    private static final int ROSTER_SPOTS = 16;
    private static final int WIDE_RECEIVER_SLOT = 4;
    private static final int RUNNING_BACK_SLOT = 2;
    private static final int USER = 0;
    private static final int RIVAL = 1;
    private static final List<String> TEAMS = List.of("ARI", "ATL", "BAL", "BUF", "CAR", "CHI",
            "CIN", "CLE", "DAL", "DEN", "DET", "GB", "HOU", "IND", "JAX", "KC", "LAC", "LAR",
            "LV", "MIA", "MIN", "NE", "NO", "NYG", "NYJ", "PHI", "PIT", "SEA", "SF", "TB", "TEN",
            "WAS");

    private final WireMockServer sleeper;
    private final int week;
    private Instant kickoff;
    private final ObjectNode league;
    private final ArrayNode rosters;
    private final ObjectNode projections = projections();
    private final ObjectNode players = playersFile();
    private final Map<String, Instant> kickoffs = new HashMap<>();

    /**
     * Starts from the healthy league, where the user rosters neither
     * player and has five open roster spots. The final runs through week 18,
     * so week 17 still has a week after it.
     */
    public RosterMoveLeague(WireMockServer sleeper, int week, Instant now) {
        this.sleeper = sleeper;
        this.week = week;
        this.kickoff = now.plus(Duration.ofDays(3));
        this.league = (ObjectNode) read("sleeper/league-in-season.json");
        ((ObjectNode) league.get("settings")).put("playoff_round_type", 1);
        this.rosters = (ArrayNode) read("sleeper/rosters.json");
        players(RIVAL).removeAll();
    }

    public RosterMoveLeague startingHarrison() {
        return starting(HARRISON, WIDE_RECEIVER_SLOT);
    }

    public RosterMoveLeague benchingHarrison() {
        players(USER).add(HARRISON);
        return this;
    }

    public RosterMoveLeague projecting(String playerId, int receivingYards) {
        projections.putObject(playerId).put("rec_yd", receivingYards);
        return this;
    }

    public RosterMoveLeague injured(String playerId, String designation) {
        ((ObjectNode) players.get(playerId)).put("injury_status", designation);
        return this;
    }

    public RosterMoveLeague injured(String playerId, String designation, String bodyPart) {
        ((ObjectNode) players.get(playerId)).put("injury_body_part", bodyPart);
        return injured(playerId, designation);
    }

    public RosterMoveLeague onTeam(String playerId, String team) {
        ((ObjectNode) players.get(playerId)).put("team", team);
        return this;
    }

    public RosterMoveLeague startingBarkley() {
        return starting(BARKLEY, RUNNING_BACK_SLOT);
    }

    public RosterMoveLeague startingBarkleyIn(int slot) {
        return starting(BARKLEY, slot);
    }

    /** Puts a player in a starting slot, or empties it with "0", and leaves the bench alone. */
    public RosterMoveLeague lineup(int slot, String playerId) {
        ((ArrayNode) rosters.get(USER).get("starters")).set(slot, playerId);
        return this;
    }

    public RosterMoveLeague slotType(int slot, String type) {
        ((ArrayNode) league.get("roster_positions")).set(slot, type);
        return this;
    }

    public RosterMoveLeague withBarkleyOnTheUsersReserve() {
        players(USER).add(BARKLEY);
        ((ArrayNode) rosters.get(USER).get("reserve")).add(BARKLEY);
        return this;
    }

    public RosterMoveLeague rivalRosters(String playerId) {
        players(RIVAL).add(playerId);
        return this;
    }

    public RosterMoveLeague nobodyRosters(String playerId) {
        ArrayNode players = players(USER);
        for (int index = players.size() - 1; index >= 0; index--) {
            if (playerId.equals(players.get(index).asText())) {
                players.remove(index);
            }
        }
        return this;
    }

    public RosterMoveLeague userRosters(String playerId) {
        players(USER).add(playerId);
        return this;
    }

    public RosterMoveLeague withAFullRoster() {
        for (int filler = 0; players(USER).size() < ROSTER_SPOTS; filler++) {
            players(USER).add("99" + filler);
        }
        return this;
    }

    public RosterMoveLeague withNoReserveSlots() {
        ((ObjectNode) league.get("settings")).put("reserve_slots", 0);
        return this;
    }

    public RosterMoveLeague endingInWeek17() {
        ((ObjectNode) league.get("settings")).put("playoff_round_type", 0);
        return this;
    }

    public RosterMoveLeague dynasty() {
        ((ObjectNode) league.get("settings")).put("type", 2);
        return this;
    }

    public RosterMoveLeague keeper() {
        ((ObjectNode) league.get("settings")).put("type", 1).put("max_keepers", 3);
        return this;
    }

    public RosterMoveLeague beforeTheDraft() {
        league.put("status", "pre_draft");
        return this;
    }

    public RosterMoveLeague everyGameAt(Instant kickoff) {
        this.kickoff = kickoff;
        return this;
    }

    /** Moves the kickoff of a team's game, which every other game starts with otherwise. */
    public RosterMoveLeague kickingOff(String team, Instant kickoff) {
        kickoffs.put(team, kickoff);
        return this;
    }

    /** Stubs every Sleeper answer a Check in this week reads. */
    public void stub() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.noNewsByDefault(sleeper);
        ObjectNode state = (ObjectNode) read("sleeper/state-nfl.json");
        state.put("week", week).put("leg", week).put("display_week", week);
        body(SleeperStubs.STATE_PATH, state);
        body(SleeperStubs.LEAGUE_PATH, league);
        body(SleeperStubs.ROSTERS_PATH, rosters);
        body(SleeperStubs.PLAYERS_PATH, players);
        body("/v1/projections/nfl/regular/2026/" + week, projections);
        body("/scores/nfl/regular/2026/" + week, games());
        body(SleeperStubs.LEAGUE_PATH + "/transactions/" + week,
                OttoJson.MAPPER.createArrayNode());
        body(SleeperStubs.LEAGUE_PATH + "/transactions/" + (week - 1),
                OttoJson.MAPPER.createArrayNode());
    }

    /** Puts a player in a starting slot and off the roster whoever held it. */
    public RosterMoveLeague starting(String playerId, int slot) {
        ArrayNode starters = (ArrayNode) rosters.get(USER).get("starters");
        String displaced = starters.get(slot).asText();
        starters.set(slot, playerId);
        ArrayNode players = players(USER);
        for (int index = 0; index < players.size(); index++) {
            if (displaced.equals(players.get(index).asText())) {
                players.set(index, playerId);
            }
        }
        return this;
    }

    private ArrayNode players(int roster) {
        return (ArrayNode) rosters.get(roster).get("players");
    }

    private static ObjectNode playersFile() {
        ObjectNode players = (ObjectNode) read("sleeper/players-nfl.json");
        player(players, HARRISON, "Marvin Harrison Jr.", "WR", "HOU");
        player(players, BIGSBY, "Tank Bigsby", "RB", "PHI");
        player(players, DOBBINS, "J.K. Dobbins", "RB", "JAX");
        player(players, RODRIGUEZ, "Chris Rodriguez Jr.", "RB", "JAX");
        player(players, KAMARA, "Alvin Kamara", "RB", "NO");
        player(players, WALKER, "Kenneth Walker III", "RB", "KC");
        player(players, WALLACE, "Harrison Wallace III", "WR", "ARI");
        player(players, DILLON, "AJ Dillon", "RB", "PHI");
        ((ObjectNode) players.get(BARKLEY)).put("injury_status", "IR");
        return players;
    }

    private static void player(ObjectNode players, String playerId, String name,
            String position, String team) {
        players.putObject(playerId).put("player_id", playerId).put("full_name", name)
                .put("position", position).put("team", team).put("status", "Active")
                .putNull("injury_status")
                .putArray("fantasy_positions").add(position);
    }

    private static ObjectNode projections() {
        ObjectNode projections = (ObjectNode) read("sleeper/projections-2026-2.json");
        projections.putObject(HARRISON).put("rec", 5).put("rec_yd", 65);
        projections.putObject(BIGSBY).put("rush_yd", 70).put("rush_td", 0.6).put("rec", 1);
        projections.putObject(DOBBINS).put("rush_yd", 60).put("rush_td", 0.4).put("rec", 1);
        projections.putObject(RODRIGUEZ).put("rush_yd", 15);
        projections.putObject(DILLON).put("rush_yd", 60).put("rush_td", 0.6).put("rec", 2);
        projections.remove(BARKLEY);
        return projections;
    }

    private ArrayNode games() {
        ArrayNode games = OttoJson.MAPPER.createArrayNode();
        List<String> teams = new ArrayList<>(TEAMS);
        while (!teams.isEmpty()) {
            String away = teams.removeFirst();
            String home = teams.removeFirst();
            ObjectNode game = games.addObject();
            game.put("status", "pre_game").put("week", week).put("season", "2026")
                    .put("season_type", "regular").put("sport", "nfl")
                    .put("game_id", "2026%02d%s".formatted(week, home))
                    .put("start_time", kickoffs.getOrDefault(away, kickoffs.getOrDefault(home,
                            kickoff)).toEpochMilli());
            game.putObject("metadata").put("home_team", home).put("away_team", away);
        }
        return games;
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
