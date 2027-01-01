package otto.recap;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import otto.directory.PlayerHealth;
import otto.matchup.Position;
import otto.nflverse.Coverage;
import otto.nflverse.ExpectedPoints;
import otto.nflverse.FtnCharting;
import otto.nflverse.NflverseStore;
import otto.nflverse.PlayByPlay;
import otto.nflverse.PlayerUsage;
import otto.nflverse.Players;
import otto.nflverse.SnapCounts;
import otto.nflverse.WeeklyStats;

import static org.assertj.core.api.Assertions.assertThat;

/** One receiver and his quarterback over four charted weeks, for weeks no recorded one shows. */
class BadWeeksTest {

    private static final Instant AT = Instant.parse("2026-12-30T12:00:00Z");
    private static final Coverage COVERAGE = new Coverage(1, List.of());
    private static final int WEEKS = 4;
    private static final int TEAM_TARGETS = 30;
    private static final char CAUGHT = 'C';
    private static final char DROPPED = 'D';
    private static final char UNCATCHABLE = 'U';
    private static final char BOBBLED_BUT_CAUGHT = 'B';
    private static final char FROM_ANOTHER_PASSER = 'X';

    private static PlayerUsage usage(String... weeks) {
        List<WeeklyStats.StatLine> stats = new ArrayList<>();
        List<PlayByPlay.Opportunity> plays = new ArrayList<>();
        List<PlayByPlay.Dropback> dropbacks = new ArrayList<>();
        List<FtnCharting.Throws> charted = new ArrayList<>();
        IntStream.rangeClosed(1, weeks.length).forEach(week -> {
            String game = "2026_0%d_ARI_SEA".formatted(week);
            String passes = weeks[week - 1];
            stats.add(line("receiver", "Marvin Harrison Jr.", "WR", week, Map.of("rec_tgt",
                    (double) passes.length())));
            stats.add(line("teammate", "Trey McBride", "TE", week, Map.of("rec_tgt", 1.0)));
            stats.add(line("passer", "Kyler Murray", "QB", week, Map.of("pass_yd", 247.0,
                    "pass_td", 1.0)));
            if (passes.indexOf(FROM_ANOTHER_PASSER) >= 0) {
                stats.add(line("starter", "Jacoby Brissett", "QB", week, Map.of("pass_yd", 80.0)));
            }
            List<String> catchable = new ArrayList<>();
            List<String> dropped = new ArrayList<>();
            for (int play = 0; play <= passes.length(); play++) {
                String playId = String.valueOf(play);
                boolean his = play < passes.length();
                char result = his ? passes.charAt(play) : CAUGHT;
                plays.add(new PlayByPlay.Opportunity(game, playId, week, "ARI", "SEA",
                        PlayByPlay.Kind.TARGET, his ? "receiver" : "teammate", 50, 10, 1, 900,
                        result == DROPPED || result == UNCATCHABLE ? null : 10, null,
                        null, null, null, null, null));
                dropbacks.add(new PlayByPlay.Dropback(game, playId, week, "ARI", "SEA",
                        result == FROM_ANOTHER_PASSER ? "starter" : "passer", false, 0.0,
                        null, false, false));
                if (result != UNCATCHABLE) {
                    catchable.add(playId);
                }
                if (result == DROPPED || result == BOBBLED_BUT_CAUGHT) {
                    dropped.add(playId);
                }
            }
            charted.add(new FtnCharting.Throws(game, catchable, dropped, List.of()));
        });
        return PlayerUsage.from(new NflverseStore(null) {
            @Override
            public Optional<WeeklyStats> weeklyStats() {
                return Optional.of(new WeeklyStats("2026", false, AT, AT, COVERAGE, stats));
            }

            @Override
            public Optional<PlayByPlay> playByPlay() {
                return Optional.of(new PlayByPlay("2026", false, AT, AT, COVERAGE, plays,
                        dropbacks, List.of(), List.of(), List.of()));
            }

            @Override
            public Optional<FtnCharting> ftnCharting() {
                return Optional.of(new FtnCharting("2026", AT, AT, COVERAGE, List.of(), List.of(),
                        List.of(), charted));
            }

            @Override
            public Optional<Players> players() {
                return Optional.empty();
            }

            @Override
            public Optional<SnapCounts> snapCounts() {
                return Optional.empty();
            }

            @Override
            public Optional<ExpectedPoints> expectedPoints() {
                return Optional.empty();
            }
        }).orElseThrow();
    }

    private static WeeklyStats.StatLine line(String gsisId, String name, String position, int week,
            Map<String, Double> stats) {
        return new WeeklyStats.StatLine(gsisId, name, position, "ARI", "SEA", week,
                new WeeklyStats.Usage(TEAM_TARGETS, 20, null, null, null, null, null, null),
                stats);
    }

    private static Explanation explain(PlayerUsage usage, String gsisId, String name,
            Position position, double points, Map<String, Double> stats) {
        return BadWeeks.explain(new PlayerWeek(gsisId, name, position, PlayerHealth.ACTIVE,
                PlayerWeek.Place.STARTING, WEEKS, false, OptionalDouble.of(points),
                OptionalInt.of(30), false, OptionalDouble.of(10), OptionalInt.of(12)), usage,
                stats).orElseThrow();
    }

    private static Explanation harrison(PlayerUsage usage) {
        return explain(usage, "receiver", "Marvin Harrison Jr.", Position.WR, 3,
                Map.of("rec_tgt", (double) usage.games("receiver").getLast().volume().targets()));
    }

    @Test
    void aNameThatEndsInAPeriodDoesNotGetASecondOne() {
        assertThat(harrison(usage("CCCC", "CCCC", "CCCC", "CUUU")).message())
                .startsWith("<b>Keep starting Marvin Harrison Jr.</b>\n\n");
    }

    @Test
    void targetsHeCouldNotCatchAreNotHeldAgainstHim() {
        assertThat(harrison(usage("CC", "CC", "CC", "UU")).message())
                .contains("\n\nNone of his 2 targets were catchable.\n\n");
    }

    @Test
    void whyAddsToAQuarterbacksBetterWeek() {
        Explanation better = explain(usage("CC", "CC", "CC", "CC"), "passer", "Kyler Murray",
                Position.QB, 14, Map.of("pass_yd", 247.0, "pass_td", 1.0));

        assertThat(better.message())
                .contains("He scored 14.0 points, and he averages 10.0 in his other games.");
        assertThat(better.why()).isEqualTo("He threw for 247 yards and 1 touchdown.");
    }

    @Test
    void aPassHeBobbledButCaughtIsNotADrop() {
        assertThat(usage("BC").games("receiver").getFirst().targeted().dropped()).isZero();
    }

    @Test
    void aQuarterbackSomeoneElseThrewForIsNotOneToKeepStarting() {
        Explanation benched = explain(usage("CCCC", "CCCC", "CCCC", "XXXX"), "passer",
                "Kyler Murray", Position.QB, 2, Map.of("pass_yd", 20.0));

        assertThat(benched.message()).contains("Someone else did most of the throwing in week 4")
                .doesNotContain("Keep starting");
    }
}
