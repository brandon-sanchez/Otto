package otto.nflverse;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import otto.storage.DocumentBackend;
import otto.storage.JsonStore;

import static org.assertj.core.api.Assertions.assertThat;

class OlderStoredFeedsTest {

    private static final Instant AT = Instant.parse("2026-10-01T12:00:00Z");

    private final Map<String, byte[]> documents = new HashMap<>();

    private final JsonStore store = new JsonStore(new DocumentBackend() {
        @Override
        public Optional<byte[]> load(String name) {
            return Optional.ofNullable(documents.get(name));
        }

        @Override
        public void store(String name, byte[] json) {
            documents.put(name, json);
        }

        @Override
        public void delete(String name) {
            documents.remove(name);
        }
    });

    private void storeWithout(String name, Object value, String field, String empty) {
        store.write(name, value);
        store.flush();
        String json = new String(documents.get(name), StandardCharsets.UTF_8);
        String without = json.replaceAll(",\\s*\"%s\"\\s*:\\s*%s".formatted(field, empty), "");
        assertThat(without).isNotEqualTo(json);
        documents.put(name, without.getBytes(StandardCharsets.UTF_8));
    }

    private void storeWithoutDropbacks(String name, Object value) {
        storeWithout(name, value, "dropbacks", "\\[\\s*]");
    }

    @Test
    void aChartingCopyWithoutDropbacksLoadsHoldingNone() {
        storeWithoutDropbacks("ftn", new FtnCharting("2026", AT, AT,
                new Coverage(1, List.of()), List.of(), List.of(), List.of(), List.of()));

        assertThat(store.read("ftn", FtnCharting.class))
                .hasValueSatisfying(charting -> assertThat(charting.dropbacks()).isEmpty());
    }

    @Test
    void aPlayByPlayCopyWithoutDropbacksLoadsHoldingNone() {
        storeWithoutDropbacks("pbp", new PlayByPlay("2026", false, AT, AT,
                new Coverage(1, List.of()), List.of(), List.of(), List.of(), List.of(),
                List.of()));

        assertThat(store.read("pbp", PlayByPlay.class))
                .hasValueSatisfying(plays -> assertThat(plays.dropbacks()).isEmpty());
    }

    @Test
    void aChartingCopyWithoutSnapsLoadsHoldingNone() {
        storeWithout("ftn", new FtnCharting("2026", AT, AT, new Coverage(1, List.of()), List.of(),
                List.of(), List.of(), List.of()), "games", "\\[\\s*]");

        assertThat(store.read("ftn", FtnCharting.class))
                .hasValueSatisfying(charting -> assertThat(charting.games()).isEmpty());
    }

    @Test
    void aChartingCopyWithoutJudgedPassesLoadsHoldingNone() {
        storeWithout("ftn", new FtnCharting("2026", AT, AT, new Coverage(1, List.of()), List.of(),
                List.of(), List.of(), List.of()), "throwsByGame", "\\[\\s*]");

        assertThat(store.read("ftn", FtnCharting.class))
                .hasValueSatisfying(charting -> assertThat(charting.throwsByGame()).isEmpty());
    }

    @Test
    void aStoredSnapReadsBackAsItWasWritten() {
        FtnCharting charting = new FtnCharting("2026", AT, AT, new Coverage(1, List.of()),
                List.of(), List.of(), List.of(new FtnCharting.Game("2026_01_SF_LA", List.of(
                        new FtnCharting.Snap("40", FtnCharting.Formation.PISTOL, 8, true, false,
                                true, false, true, 0, false),
                        new FtnCharting.Snap("62", null, null, false, true, false, true, false,
                                null, true)))),
                List.of(new FtnCharting.Throws("2026_01_SF_LA", List.of("40"), List.of(),
                        List.of("40"))));
        store.write("ftn", charting);

        assertThat(store.read("ftn", FtnCharting.class)).contains(charting);
    }

    @Test
    void aPlayByPlayCopyThatNeverKeptSacksSaysSoInsteadOfNone() {
        storeWithout("pbp", new PlayByPlay("2026", false, AT, AT, new Coverage(1, List.of()),
                List.of(), List.of(new PlayByPlay.Dropback("2026_01_SF_LA", "40", 1, "SF", "LAR",
                        "00-0036389", false, null, null, false, false)), List.of(), List.of(), List.of()),
                "(?:sack|hit)", "false");

        assertThat(store.read("pbp", PlayByPlay.class)).hasValueSatisfying(plays ->
                assertThat(plays.dropbacks()).singleElement().satisfies(play -> {
                    assertThat(play.sack()).isNull();
                    assertThat(play.hit()).isNull();
                }));
    }

    @Test
    void aPlayByPlayCopyWithoutPlayDetailLoadsWithTheDetailUnknown() {
        documents.put("pbp", """
                {"season": "2026", "priorSeasonFinal": false,
                 "assetUpdatedAt": "2026-10-01T12:00:00Z", "checkedAt": "2026-10-01T12:00:00Z",
                 "coverage": {"contentVersion": 4, "units": []},
                 "rows": [{"gameId": "2026_01_SF_LA", "playId": "40", "week": 1, "team": "SF",
                           "defense": "LAR", "kind": "TARGET", "gsisId": "00-0041021",
                           "yardline100": 14, "airYards": 9}],
                 "dropbacks": [{"gameId": "2026_01_SF_LA", "playId": "40", "week": 1,
                                "offense": "SF", "defense": "LAR", "passerId": "00-0036389",
                                "scramble": false}]}
                """.getBytes(StandardCharsets.UTF_8));

        PlayByPlay plays = store.read("pbp", PlayByPlay.class).orElseThrow();

        assertThat(plays.rows()).singleElement()
                .satisfies(target -> assertThat(target.down()).isNull());
        assertThat(plays.dropbacks()).singleElement()
                .satisfies(dropback -> assertThat(dropback.epa()).isNull());
        assertThat(plays.neutralPlays()).isEmpty();
        assertThat(plays.extras()).isEmpty();
        assertThat(plays.wipedTouchdowns()).isEmpty();
    }
}
