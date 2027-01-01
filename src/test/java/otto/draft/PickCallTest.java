package otto.draft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Players go in the order they are listed, and each is named after his position and value. */
class PickCallTest {

    private static final Need BACK = new Need("RB", new Need.Reason.Wanted());
    private static final Need TIGHT_END = new Need("TE", new Need.Reason.Wanted());

    private static Prospect player(String position, int value, Integer nflRound, int turn) {
        return new Prospect(Optional.empty(), position + value, position, value,
                Optional.ofNullable(nflRound), turn);
    }

    private static PlayerPool pool(boolean nflDraftHeld, Object... rows) {
        List<Prospect> players = new ArrayList<>();
        for (int row = 0; row < rows.length; row += 3) {
            players.add(player((String) rows[row], (int) rows[row + 1], (Integer) rows[row + 2],
                    row / 3 + 1));
        }
        return new PlayerPool(players, true, true, true, nflDraftHeld, 0);
    }

    private static String taken(PlayerPool pool, int gone, Need... needs) {
        return switch (PickCall.decide(pool, gone, Arrays.asList(needs))) {
            case PickCall.Take take -> "take " + take.player().name();
            case PickCall.PassOnNeed pass -> "pass on the need for " + pass.player().name();
            case PickCall.LongShot shot -> "long shot";
            case PickCall.NobodyListed _ -> "nobody";
        };
    }

    @Test
    void needDecidesUpToATenPercentGap() {
        assertThat(taken(pool(true, "WR", 1100, 1, "RB", 1000, 1), 0, BACK))
                .isEqualTo("take RB1000");
        assertThat(taken(pool(true, "WR", 1101, 1, "RB", 1000, 1), 0, BACK))
                .isEqualTo("pass on the need for WR1101");
    }

    @Test
    void theMostPressingNeedWithSomeoneCloseWins() {
        PlayerPool pool = pool(true, "WR", 1050, 1, "TE", 1020, 1, "RB", 700, 1);

        assertThat(taken(pool, 0, BACK, TIGHT_END)).isEqualTo("take TE1020");
    }

    @Test
    void playersWhoUsuallyGoEarlierAreNotCountedOn() {
        PlayerPool pool = pool(true, "RB", 2000, 1, "WR", 1500, 1, "TE", 900, 1);

        assertThat(taken(pool, 1, BACK)).isEqualTo("pass on the need for WR1500");
        assertThat(taken(pool, 3, BACK)).isEqualTo("nobody");
    }

    @Test
    void aPickIsALongShotWhenMostOfTheBestLeftWentLateInTheNflDraft() {
        Object[] late = {"WR", 1000, 6, "WR", 980, null, "RB", 960, 3, "RB", 700, 5, "TE", 600, 2};

        assertThat(taken(pool(true, late), 0, BACK)).isEqualTo("long shot");
        assertThat(taken(pool(false, late), 0, BACK)).isEqualTo("take RB960");
    }

    @Test
    void aLatePickWhoStandsOutIsNotALongShot() {
        assertThat(taken(pool(true, "RB", 2000, 4, "WR", 1000, 5, "WR", 900, 6, "TE", 800, 7), 0,
                BACK)).isEqualTo("take RB2000");
    }

    @Test
    void withoutANeedTheBestPlayerIsTaken() {
        assertThat(taken(pool(true, "WR", 1500, 1, "RB", 1000, 1), 0)).isEqualTo("take WR1500");
    }
}
