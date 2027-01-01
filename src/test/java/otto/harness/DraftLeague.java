package otto.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.Map;
import java.util.stream.IntStream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;

import otto.storage.OttoJson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

/**
 * The dynasty fixture league in May 2026, a rookie draft away from the season.
 * All 12 teams hold the same six kinds of veterans, except that the user's
 * backs are Derrick Henry and Aaron Jones, both 32. The rookies are the real
 * 2026 class at its real Superflex values from December 2026, and people
 * draft them in the order of those values.
 */
public final class DraftLeague {

    public static final int USER = 1;

    /** The rookies whose real 2026 games {@link #inSeason} publishes. */
    public static final String HURST = "13317";
    public static final String COLEMAN = "13345";

    private static final int LAST_REGULAR_WEEK = 14;

    private static final Map<String, String> GSIS_IDS = Map.of(HURST, "00-0041048", COLEMAN,
            "00-0041496");

    private static final String DRAFT_ID = "9001";
    private static final int TEAMS = 12;
    private static final List<String> VETERANS = List.of("QB", "QB", "RB", "RB", "WR", "WR",
            "WR", "WR", "TE");

    private final WireMockServer sleeper;
    private final WireMockServer fantasyCalc;
    private final WireMockServer nflverse;
    private final ObjectNode league = (ObjectNode) read("sleeper/league-dynasty.json");
    private final ObjectNode players = OttoJson.MAPPER.createObjectNode();
    private final ArrayNode rosters = OttoJson.MAPPER.createArrayNode();
    private final ArrayNode values = OttoJson.MAPPER.createArrayNode();
    private final List<String[]> rookies = new ArrayList<>();
    private final ObjectNode draft = OttoJson.MAPPER.createObjectNode();
    private final ArrayNode made = OttoJson.MAPPER.createArrayNode();
    private final ArrayNode traded = OttoJson.MAPPER.createArrayNode();
    private boolean drafted = true;
    private boolean dynasty = true;
    private boolean snake;
    private int week = 2;
    private boolean positions = true;
    private int onFantasyCalc = Integer.MAX_VALUE;
    private boolean nflDraftHeld = true;
    private final List<Pro> pros = new ArrayList<>();
    private final List<String> quarterbacks = new ArrayList<>();

    public DraftLeague(WireMockServer sleeper, WireMockServer fantasyCalc,
            WireMockServer nflverse) {
        this.sleeper = sleeper;
        this.fantasyCalc = fantasyCalc;
        this.nflverse = nflverse;
        league.put("status", "pre_draft");
        for (int team = 1; team <= TEAMS; team++) {
            ArrayNode his = rosters.addObject().put("roster_id", team)
                    .put("owner_id", String.valueOf(777000 + team)).putArray("players");
            for (int spot = 0; spot < VETERANS.size(); spot++) {
                String position = VETERANS.get(spot);
                String id = "%d%02d".formatted(700 + team, spot);
                veteran(id, "Veteran " + id, position, 3000, 25);
                his.add(id);
            }
        }
        veteran("70102", "Derrick Henry", "RB", 900, 32.4);
        veteran("70103", "Aaron Jones", "RB", 400, 32.0);
        Fixtures.read("market/rookies-2026.csv").lines().skip(1)
                .map(line -> line.split(",", -1)).forEach(rookies::add);
        draft.put("draft_id", DRAFT_ID).put("season", "2026").put("status", "pre_draft")
                .put("type", "linear");
        draft.putObject("settings").put("teams", TEAMS).put("rounds", 4).put("player_type", 1);
        draft.putNull("draft_order");
        ObjectNode slots = draft.putObject("slot_to_roster_id");
        IntStream.rangeClosed(1, TEAMS).forEach(slot -> slots.put(String.valueOf(slot), slot));
    }

    /**
     * Makes it a redraft league about to draft 60 players: nobody holds one,
     * and it also starts a kicker and a defense.
     */
    public DraftLeague redraft() {
        dynasty = false;
        ((ObjectNode) league.get("settings")).put("type", 0);
        ((ArrayNode) league.get("roster_positions")).add("K").add("DEF");
        rosters.forEach(roster -> ((ArrayNode) roster.get("players")).removeAll());
        rookies.clear();
        values.removeAll();
        Fixtures.read("market/redraft-2026.csv").lines().skip(1)
                .map(line -> line.split(",", -1)).forEach(rookies::add);
        ((ObjectNode) draft.get("settings")).put("rounds", 15).put("player_type", 0);
        snake = true;
        return type("snake");
    }

    /** Makes it a redraft league already playing, with everyone's team as it is. */
    public DraftLeague redraftInSeason() {
        dynasty = false;
        ((ObjectNode) league.get("settings")).put("type", 0);
        return this;
    }

    /** Makes it a keeper league where the user keeps these players. */
    public DraftLeague keeping(String... playerIds) {
        ((ObjectNode) league.get("settings")).put("type", 1).put("max_keepers", 3);
        ArrayNode kept = ((ObjectNode) rosters.get(0)).putArray("keepers");
        for (String id : playerIds) {
            kept.add(id);
            ((ArrayNode) rosters.get(0).get("players")).add(id);
        }
        return this;
    }

    /** Leaves players on a team from last season, with no word on who it keeps. */
    public DraftLeague stillHolding(int team, String... playerIds) {
        for (String id : playerIds) {
            ((ArrayNode) rosters.get(team - 1).get("players")).add(id);
        }
        return this;
    }

    /** Makes it a dynasty league's first draft, which takes everyone. */
    public DraftLeague startup() {
        redraft();
        dynasty = true;
        ((ObjectNode) league.get("settings")).put("type", 2);
        return this;
    }

    /** Sets the order so the user picks from this slot and the rest keep theirs. */
    public DraftLeague orderedWithUserPicking(int slot) {
        draft.putObject("draft_order").put("777001", slot);
        ObjectNode slots = (ObjectNode) draft.get("slot_to_roster_id");
        slots.put("1", slot).put(String.valueOf(slot), USER);
        return this;
    }

    /** Moves the league to a week of the 2026 season, with trades open all year. */
    public DraftLeague inSeason(int week) {
        this.week = week;
        league.put("status", "in_season");
        ((ObjectNode) league.get("settings")).put("trade_deadline", 99);
        return withoutADraft();
    }

    public DraftLeague tradesClosedAfter(int week) {
        ((ObjectNode) league.get("settings")).put("trade_deadline", week);
        return this;
    }

    public DraftLeague rivalHolds(String id) {
        ((ArrayNode) rosters.get(1).get("players")).add(id);
        return this;
    }

    /** Makes the user's players at a position the least valuable in the league. */
    public DraftLeague userIsShortAt(String position) {
        rosters.get(0).get("players").forEach(id -> {
            if (position.equals(players.path(id.asText()).path("position").asText())) {
                valued(id.asText(), 500);
            }
        });
        return this;
    }

    /** Makes a team's veterans the least valuable in the league. */
    public DraftLeague worthLittle(int team) {
        for (int spot = 0; spot < VETERANS.size(); spot++) {
            valued("%d%02d".formatted(700 + team, spot), 300);
        }
        return this;
    }

    public DraftLeague renamed(String rookieId, String name) {
        rookies.stream().filter(rookie -> rookie[0].equals(rookieId))
                .forEach(rookie -> rookie[1] = name);
        return this;
    }

    public DraftLeague rounds(int rounds) {
        ((ObjectNode) draft.get("settings")).put("rounds", rounds);
        return this;
    }

    public DraftLeague type(String type) {
        draft.put("type", type);
        return this;
    }

    public DraftLeague withoutADraft() {
        drafted = false;
        return this;
    }

    /** Leaves the class to DynastyProcess, as in the weeks before FantasyCalc lists it. */
    public DraftLeague pricedByDynastyProcessAlone() {
        onFantasyCalc = 0;
        return this;
    }

    /** Cuts the class to its first players, and FantasyCalc to fewer still. */
    public DraftLeague classOf(int size, int onFantasyCalc) {
        rookies.subList(size, rookies.size()).clear();
        this.onFantasyCalc = onFantasyCalc;
        return this;
    }

    public DraftLeague withoutDraftPositions() {
        positions = false;
        return this;
    }

    public DraftLeague beforeTheNflDraft() {
        nflDraftHeld = false;
        return this;
    }

    /** Adds a rookie people draft after everyone else. */
    public DraftLeague rookieDraftedLast(String id, String name, String position, int value,
            String round) {
        rookies.add(new String[] {id, name, position, String.valueOf(value), round});
        return this;
    }

    /** Adds a rookie people draft first; a blank id is one Sleeper doesn't list. */
    public DraftLeague rookieDraftedFirst(String id, String name, String position, int value,
            String round) {
        rookies.addFirst(new String[] {id, name, position, String.valueOf(value), round});
        return this;
    }

    public DraftLeague withoutTheClass() {
        rookies.clear();
        return this;
    }

    /** Makes the next pick of the draft. */
    public DraftLeague picked(String playerId) {
        int pick = made.size() + 1;
        made.addObject().put("player_id", playerId).put("round", (pick - 1) / TEAMS + 1)
                .put("pick_no", pick).put("roster_id", ownerOf(pick));
        draft.put("status", "drafting");
        return this;
    }

    /** Makes this many picks, each team taking the most valuable player left. */
    public DraftLeague pickInOrder(int picks) {
        rookies.stream().limit(picks).toList().forEach(player -> picked(player[0]));
        return this;
    }

    private int ownerOf(int pick) {
        int place = (pick - 1) % TEAMS + 1;
        boolean backwards = snake && (pick - 1) / TEAMS % 2 == 1;
        return draft.get("slot_to_roster_id")
                .get(String.valueOf(backwards ? TEAMS + 1 - place : place)).asInt();
    }

    /** Hands a pick issued to one team to another. */
    public DraftLeague traded(int round, int from, int to) {
        traded.addObject().put("season", "2026").put("round", round).put("roster_id", from)
                .put("owner_id", to).put("previous_owner_id", from);
        return this;
    }

    public DraftLeague userHolds(String id, String name, String position, int value, double age) {
        veteran(id, name, position, value, age);
        ((ArrayNode) rosters.get(0).get("players")).add(id);
        return this;
    }

    /**
     * Puts a player nflverse knows on a team in the league.
     *
     * @param team his roster, or 0 for a free agent in the league
     * @param nfl his NFL team, or null for a free agent
     */
    public DraftLeague pro(int team, String id, String name, String position, String nfl,
            int value, double age) {
        veteran(id, name, position, value, age);
        ((ObjectNode) players.get(id)).put("team", nfl);
        pros.add(new Pro(id, position, 0, 0, 0));
        if (team > 0) {
            ((ArrayNode) rosters.get(team - 1).get("players")).add(id);
        }
        return this;
    }

    /** Gives a pro this many games, all alike, from week 1. */
    public DraftLeague played(String id, int games, int catches, int yards) {
        pros.replaceAll(pro -> pro.id().equals(id)
                ? new Pro(id, pro.position(), games, catches, yards) : pro);
        return this;
    }

    /** Says how far a pro's trade value moved over the last month. */
    public DraftLeague valueMoved(String id, int change) {
        values.forEach(row -> {
            if (row.path("player").path("sleeperId").asText().equals(id)) {
                ((ObjectNode) row).put("trend30Day", change);
            }
        });
        return this;
    }

    /** Gives a team its record, with 100 points scored for each win. */
    public DraftLeague record(int team, int wins, int losses) {
        ((ObjectNode) rosters.get(team - 1)).putObject("settings").put("wins", wins)
                .put("losses", losses).put("ties", 0).put("fpts", 100 * wins);
        return this;
    }

    /** Prices a future rookie pick, such as "2027 1st (Early)". */
    public DraftLeague pickValued(String name, int value) {
        values.addObject().put("value", value).putObject("player").put("id", values.size())
                .put("name", name).put("position", "PICK")
                .put("sleeperId", "FP_" + name);
        return this;
    }

    public DraftLeague hurt(String id, String status, String bodyPart) {
        ((ObjectNode) players.get(id)).put("injury_status", status)
                .put("injury_body_part", bodyPart);
        return this;
    }

    /** Makes a pro the first quarterback on his team's depth chart. */
    public DraftLeague starting(String id, String birthDate) {
        quarterbacks.add(id);
        quarterbacks.add(birthDate);
        return this;
    }

    /** Returns the id nflverse's files use for a pro. */
    public static String gsisId(String id) {
        return "00-1" + "0".repeat(Math.max(0, 6 - id.length())) + id;
    }

    private record Pro(String id, String position, int games, int catches, int yards) {
    }

    private void stubPros() {
        StringBuilder ids = new StringBuilder("sleeper_id,gsis_id,pfr_id,fantasypros_id,position\n");
        StringBuilder stats = new StringBuilder("player_id,player_display_name,position,"
                + "position_group,season,week,season_type,team,opponent_team,receptions,targets,"
                + "receiving_yards,target_share,air_yards_share,wopr,racr,receiving_epa,"
                + "carries,fumbles_lost_total,passing_2pt_conversions,passing_interceptions,"
                + "passing_tds,passing_yards,receiving_2pt_conversions,receiving_tds,"
                + "rushing_2pt_conversions,rushing_tds,rushing_yards\n");
        for (Pro pro : pros) {
            String gsis = gsisId(pro.id());
            JsonNode player = players.get(pro.id());
            ids.append("%s,%s,NA,NA,%s\n".formatted(pro.id(), gsis, pro.position()));
            for (int week = 1; week <= pro.games(); week++) {
                stats.append(("%s,%s,%s,%s,2026,%d,REG,%s,NO,%d,%d,%d"
                        + ",0.2,0.2,0.5,1,1" + ",0".repeat(11) + "\n").formatted(gsis,
                        player.path("full_name").asText(), pro.position(), pro.position(), week,
                        player.path("team").asText(), pro.catches(), pro.catches(), pro.yards()));
            }
        }
        NflverseStubs.pros(nflverse, ids.toString(), stats.toString(), depthCharts());
    }

    private void stubWeekAhead(int ahead) {
        ObjectNode projections = OttoJson.MAPPER.createObjectNode();
        TreeSet<String> teams = new TreeSet<>();
        rosters.forEach(roster -> roster.get("players").forEach(id -> {
            String team = players.path(id.asText()).path("team").asText("");
            if (!team.isEmpty()) {
                teams.add(team);
            }
            projections.putObject(id.asText()).put("rec_yd", 70.0);
        }));
        ArrayNode games = OttoJson.MAPPER.createArrayNode();
        List<String> playing = List.copyOf(teams);
        for (int index = 0; index < playing.size(); index += 2) {
            ObjectNode game = games.addObject().put("status", "pre_game")
                    .put("date", "2026-12-01").put("start_time", 1796151600000L)
                    .put("week", ahead).put("season", "2026").put("season_type", "regular")
                    .put("sport", "nfl").put("game_id", "2026%02d%d".formatted(ahead, index));
            game.putObject("metadata").put("home_team", playing.get(index)).put("away_team",
                    index + 1 < playing.size() ? playing.get(index + 1) : "NONE");
        }
        body("/v1/projections/nfl/regular/2026/" + ahead, projections);
        body("/scores/nfl/regular/2026/" + ahead, games);
    }

    private String depthCharts() {
        StringBuilder charts = new StringBuilder("dt,team,player_name,espn_id,gsis_id,pos_grp_id,"
                + "pos_grp,pos_id,pos_name,pos_abb,pos_slot,pos_rank\n");
        for (int index = 0; index < quarterbacks.size(); index += 2) {
            JsonNode player = players.get(quarterbacks.get(index));
            charts.append("2026-12-20T07:30:00Z,%s,%s,1,%s,21,3WR 1TE,8,Quarterback,QB,1,1\n"
                    .formatted(player.path("team").asText(), player.path("full_name").asText(),
                            gsisId(quarterbacks.get(index))));
        }
        return charts.toString();
    }

    public DraftLeague userHasNobodyAt(String position) {
        ArrayNode his = (ArrayNode) rosters.get(0).get("players");
        for (int index = his.size() - 1; index >= 0; index--) {
            String id = his.get(index).asText();
            if (position.equals(players.path(id).path("position").asText())) {
                his.remove(index);
            }
        }
        return this;
    }

    public DraftLeague valued(String id, int value) {
        values.forEach(row -> {
            if (row.path("player").path("sleeperId").asText().equals(id)) {
                ((ObjectNode) row).put("value", value);
            }
        });
        return this;
    }

    /** Gives the player a place among his position on FantasyCalc's list. */
    public DraftLeague rankedAtHisPosition(String id, int rank) {
        values.forEach(row -> {
            if (row.path("player").path("sleeperId").asText().equals(id)) {
                ((ObjectNode) row).put("positionRank", rank);
            }
        });
        return this;
    }

    public void stub() {
        SleeperStubs.healthyInSeason(sleeper);
        SleeperStubs.noNewsByDefault(sleeper);
        NflverseStubs.healthy(nflverse);
        rookies.stream().filter(rookie -> !rookie[0].isEmpty())
                .forEach(rookie -> player(rookie[0], rookie[1], rookie[2]));
        ObjectNode state = (ObjectNode) read("sleeper/state-nfl.json");
        body(SleeperStubs.STATE_PATH, state.put("week", week).put("leg", week)
                .put("display_week", week));
        if (week > 2) {
            NflverseStubs.risingRookiesThrough(nflverse, week - 1);
        }
        if (!pros.isEmpty()) {
            stubPros();
        }
        for (int left = week; left <= LAST_REGULAR_WEEK; left++) {
            stubWeekAhead(left);
        }
        body(SleeperStubs.LEAGUE_PATH, league);
        body(SleeperStubs.ROSTERS_PATH, rosters);
        body(SleeperStubs.PLAYERS_PATH, players);
        ArrayNode drafts = OttoJson.MAPPER.createArrayNode();
        if (drafted) {
            drafts.add(draft);
        }
        body(SleeperStubs.LEAGUE_PATH + "/drafts", drafts);
        body(SleeperStubs.LEAGUE_PATH + "/traded_picks", traded);
        body("/v1/draft/" + DRAFT_ID, draft);
        body("/v1/draft/" + DRAFT_ID + "/picks", made);
        body("/v1/draft/" + DRAFT_ID + "/traded_picks", traded);
        sleeper.stubFor(get(urlPathEqualTo("/projections/nfl/2026")).willReturn(positions
                ? json(averages()) : serverError()));
        market();
        nflverse.stubFor(get(urlEqualTo(NflverseStubs.PLAYERS_PATH)).willReturn(aResponse()
                .withBody(register())));
        NflverseStubs.stubJson(nflverse, NflverseStubs.PLAYERS_RELEASE_PATH,
                "nflverse/release-players.json");
    }

    public void draftIsOutOfReach() {
        sleeper.stubFor(get(urlEqualTo(SleeperStubs.LEAGUE_PATH + "/drafts"))
                .willReturn(serverError()));
    }

    public void marketIsOut() {
        fantasyCalc.stubFor(any(anyUrl()).willReturn(serverError()));
    }

    private void market() {
        ArrayNode rows = values.deepCopy();
        for (String[] rookie : rookies.stream().limit(onFantasyCalc).toList()) {
            ObjectNode player = rows.addObject().put("value", Integer.parseInt(rookie[3]))
                    .putObject("player").put("id", rows.size()).put("name", rookie[1])
                    .put("sleeperId", rookie[0].isEmpty() ? null : rookie[0])
                    .put("position", rookie[2]).put("maybeAge", 22.0);
            player.putObject("maybeDraftInfo").put("year", 2026);
        }
        fantasyCalc.stubFor(get(urlPathEqualTo("/values/current"))
                .withQueryParam("isDynasty", equalTo(String.valueOf(dynasty)))
                .willReturn(json(rows)));
        StringBuilder table = new StringBuilder("player,pos,team,age,draft_year,ecr_1qb,ecr_2qb,"
                + "ecr_pos,value_1qb,value_2qb,scrape_date,fp_id\n");
        if (onFantasyCalc < rookies.size()) {
            rookies.forEach(rookie -> table.append("%s,%s,FA,22,2026,,,,0,%s,2026-05-08,NA\n"
                    .formatted(rookie[1], rookie[2], rookie[3])));
            nflverse.stubFor(get(urlEqualTo(
                    "/dynastyprocess/data/master/files/values.csv"))
                    .willReturn(aResponse().withBody(table.toString())));
        }
    }

    private ArrayNode averages() {
        ArrayNode averages = OttoJson.MAPPER.createArrayNode();
        for (int turn = 0; turn < rookies.size(); turn++) {
            averages.addObject().put("player_id", rookies.get(turn)[0])
                    .putObject("stats").put(dynasty ? "adp_dynasty_2qb" : "adp_2qb",
                            40 + 4 * turn);
        }
        return averages;
    }

    private String register() {
        StringBuilder csv = new StringBuilder("gsis_id,pfr_id,display_name,position,birth_date,"
                + "last_season,draft_year,draft_round,draft_pick,draft_team\n"
                + "00-0030000,OldOl00,Old Veteran,RB,1994-01-01,2025,2017,1,5,TEN\n");
        for (int index = 0; index < quarterbacks.size(); index += 2) {
            String id = quarterbacks.get(index);
            csv.append("%s,,%s,QB,%s,2026,2009,1,1,DET\n".formatted(gsisId(id),
                    players.get(id).path("full_name").asText(), quarterbacks.get(index + 1)));
        }
        for (int index = 0; index < rookies.size() && nflDraftHeld; index++) {
            String[] rookie = rookies.get(index);
            if (!rookie[4].isEmpty()) {
                csv.append("%s,,%s,%s,2004-01-01,2026,2026,%s,%d,TB\n".formatted(
                        GSIS_IDS.getOrDefault(rookie[0], "00-009%04d".formatted(index)),
                        rookie[1].replace("Concepcion Jr.", "Concepcion"), rookie[2], rookie[4],
                        index + 1));
            }
        }
        return csv.toString();
    }

    private void veteran(String id, String name, String position, int value, double age) {
        player(id, name, position);
        valued(id, value);
        if (!values.findValuesAsText("sleeperId").contains(id)) {
            values.addObject().put("value", value).putObject("player").put("sleeperId", id)
                    .put("name", name).put("position", position).put("maybeAge", age);
        } else {
            values.forEach(row -> {
                if (row.path("player").path("sleeperId").asText().equals(id)) {
                    ((ObjectNode) row.get("player")).put("maybeAge", age);
                }
            });
        }
    }

    private void player(String id, String name, String position) {
        players.putObject(id).put("player_id", id).put("full_name", name)
                .put("position", position).put("team", "TB").put("status", "Active")
                .putNull("injury_status").putArray("fantasy_positions").add(position);
    }

    private void body(String path, JsonNode body) {
        sleeper.stubFor(get(urlEqualTo(path)).willReturn(json(body)));
    }

    private static ResponseDefinitionBuilder json(JsonNode body) {
        return aResponse().withHeader("Content-Type", "application/json")
                .withBody(body.toString());
    }

    private static JsonNode read(String fixture) {
        try {
            return OttoJson.MAPPER.readTree(Fixtures.read(fixture));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
