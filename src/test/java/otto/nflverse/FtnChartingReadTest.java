package otto.nflverse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FtnChartingReadTest {

    private static final String HEADER = "nflverse_game_id,week,nflverse_play_id,date_pulled,"
            + "read_thrown,n_blitzers,n_pass_rushers,qb_location,n_defense_box,is_motion,"
            + "is_play_action,is_rpo,is_screen_pass,is_no_huddle,is_qb_fault_sack\n";

    @Test
    void aFractionalBlitzerCountFailsTheDownloadAsDrift() {
        String csv = HEADER + "2026_04_LAC_SEA,4,20,2026-10-01T12:00:00Z,1,1.5,5"
                + ",S,6,FALSE,FALSE,FALSE,FALSE,FALSE,FALSE\n";

        assertThatThrownBy(() -> Feeds.FTN_CHARTING.read(new FeedSpec.Basis("2026", false),
                Csv.stream(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("schema drift")
                .hasMessageContaining("n_blitzers");
    }

    @Test
    void aWholeBlitzerCountWrittenWithADecimalPointIsRead() {
        String csv = HEADER + "2026_04_LAC_SEA,4,20,2026-10-01T12:00:00Z,1,2.0,5"
                + ",S,6,FALSE,FALSE,FALSE,FALSE,FALSE,FALSE\n";

        assertThat(Feeds.FTN_CHARTING.read(new FeedSpec.Basis("2026", false),
                Csv.stream(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)))))
                .singleElement()
                .satisfies(play -> assertThat(play.blitzers()).isEqualTo(2));
    }

    @Test
    void aSnapKeepsHowBothSidesLinedUp() {
        String csv = HEADER
                + "2026_04_LAC_SEA,4,20,2026-10-01T12:00:00Z,1,1,5,U,8,TRUE,TRUE,FALSE,FALSE,"
                + "TRUE,FALSE\n";

        assertThat(Feeds.FTN_CHARTING.read(new FeedSpec.Basis("2026", false),
                Csv.stream(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)))))
                .singleElement()
                .satisfies(play -> assertThat(play.snap()).isEqualTo(new FtnCharting.Snap("20",
                        FtnCharting.Formation.UNDER_CENTER, 8, true, true, false, false, true, 5,
                        false)));
    }

    @Test
    void anUnchartedFormationOrBoxIsUnknownNotZero() {
        String csv = HEADER
                + "2026_04_LAC_SEA,4,20,2026-10-01T12:00:00Z,0,0,0,0,0,FALSE,FALSE,FALSE,FALSE,"
                + "FALSE,FALSE\n";

        assertThat(Feeds.FTN_CHARTING.read(new FeedSpec.Basis("2026", false),
                Csv.stream(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)))))
                .singleElement()
                .satisfies(play -> {
                    assertThat(play.snap().formation()).isNull();
                    assertThat(play.snap().box()).isNull();
                });
    }
}
