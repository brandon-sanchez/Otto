package otto.dynasty;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import otto.research.PlayerResearch;
import otto.research.ResearchItem;

import static org.assertj.core.api.Assertions.assertThat;

/** What Otto takes from the wording of real stories, and close variations of them. */
class PlayerNewsTest {

    private static final Instant NOW = Instant.parse("2026-12-31T20:00:00Z");

    private final List<ResearchItem> stories = new ArrayList<>();

    private PlayerNewsTest story(String day, String headline, String detail) {
        stories.add(new ResearchItem("rotoballer:" + stories.size(), "rotoballer", null, headline,
                detail, null, Instant.parse(day + "T15:00:00Z"), NOW, "hash" + stories.size(),
                null, Set.of()));
        return this;
    }

    private PlayerNews about(String player) {
        return PlayerNews.of(new PlayerResearch("1", stories), player, NOW);
    }

    private static Report by(String reporter) {
        return new Report(Optional.of(reporter));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "The NFL Network's James Palmer reports that the Rams will wait. | James Palmer",
            "He is out, according to Adam Schefter of ESPN. | Adam Schefter",
            "He is out, per ESPN's Adam Schefter. | Adam Schefter",
            "He is out, according to NFL insider James Palmer. | James Palmer",
            "He was absent, Greg Auman of Fox Sports reports. | Greg Auman",
            "He sees a future, according to Michael J. Duarte. | Michael J. Duarte",
            "ESPN's Adam Schefter reported Sunday that he is out. | Adam Schefter"})
    void aReporterIsReadFromHowStoriesCreditOne(String sentence, String reporter) {
        assertThat(Report.in(sentence)).isEqualTo(by(reporter));
    }

    @ParameterizedTest
    @ValueSource(strings = {"The Rams reported to camp.", "He is out, according to reports.",
            "He is out for the season."})
    void noReporterIsMadeUp(String sentence) {
        assertThat(Report.in(sentence).reporter()).isEmpty();
    }

    @Test
    void theNewestWordOnATagWins() {
        story("2026-12-04", "Rams Will Consider Placing Franchise Tag on Puka Nacua",
                "James Palmer of NFL Network reports that the Rams will consider placing the "
                        + "franchise tag on Nacua.");
        assertThat(about("Puka Nacua").tag()).contains(by("James Palmer"));

        story("2026-12-20", "Rams Won't Use Franchise Tag on Puka Nacua",
                "The Rams will not use the franchise tag on Nacua, per ESPN's Adam Schefter.");
        assertThat(about("Puka Nacua").tag()).isEmpty();
    }

    @Test
    void aTagAlreadyUsedIsANewDeal() {
        story("2026-12-30", "Rams Place Franchise Tag on Puka Nacua",
                "The Rams placed the franchise tag on Nacua, per ESPN's Adam Schefter.");

        assertThat(about("Puka Nacua").tag()).isEmpty();
        assertThat(about("Puka Nacua").newDeal()).contains(by("Adam Schefter"));
    }

    @Test
    void anotherPlayersTagIsNotHis() {
        story("2026-12-20", "Cowboys Could Use Franchise Tag on George Pickens",
                "The Cowboys might use the franchise tag on George Pickens, per ESPN's Adam "
                        + "Schefter.");

        assertThat(about("Puka Nacua").tag()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nacua Could Sign Extension Before March",
            "Puka Nacua, Rams Fail to Reach Contract Extension",
            "Puka Nacua Yet to Reach Extension With Rams",
            "Puka Nacua Declines to Sign Contract Extension",
            "Puka Nacua Reaches 1,000 Yards in Contract Year",
            "Nacua Lands on IR in Final Year of Rookie Contract",
            "Puka Nacua, Rams Far Apart Ahead of Franchise Tag Deadline",
            "Nacua, Rams Not Close to Agreed Deal", "Nacua Wants to Sign New Contract"})
    void talkOfADealIsNotADeal(String headline) {
        story("2026-12-20", headline, "Nothing is done.");

        assertThat(about("Puka Nacua").newDeal()).isEmpty();
    }

    @Test
    void aPlayerAwayForPersonalReasonsIsInDoubt() {
        story("2026-12-31", "Bucky Irving Missing Another Practice on Thursday", "Tampa Bay "
                + "running back Bucky Irving (ankle, personal) was not seen at practice again. "
                + "While the door is open, he is not expected to play again this year.");
        story("2026-12-27", "Bucky Irving - Not expected back this season", "Irving (personal) "
                + "isn't expected to play again this season, according to Adam Schefter of ESPN.");

        PlayerNews news = about("Bucky Irving");
        assertThat(news.notBack()).contains(by("Adam Schefter"));
        assertThat(news.inDoubt()).isTrue();
    }

    @Test
    void anInjuryAndAConductSuspensionLeaveNoDoubt() {
        story("2026-12-20", "Puka Nacua Out", "Nacua isn't expected to play again this season "
                + "after surgery, and was suspended under the Personal Conduct Policy.");

        assertThat(about("Puka Nacua").inDoubt()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Stafford could retire after the season, per ESPN's Adam Schefter. | true",
            "Stafford is considering retirement. | true",
            "He has hinted at retiring. | true",
            "Stafford will retire after the season. | true",
            "Stafford will return in 2027, ending talk of retirement. | false",
            "Stafford decided against retirement. | false",
            "Stafford plans to play on and shut down retirement talk. | false",
            "Stafford said Cooper Kupp could retire after the season. | false",
            "With Davante Adams considering retirement, Stafford could throw less. | false",
            "Stafford said he is not thinking about retirement. | false",
            "Stafford plays better since the coach came out of retirement. | false"})
    void onlyTalkOfHimRetiringCounts(String sentence, boolean retiring) {
        story("2026-12-28", "Matthew Stafford Speaks", sentence);

        assertThat(about("Matthew Stafford").retiring().isPresent()).isEqualTo(retiring);
    }

    @Test
    void healthyForNextSeasonIsReadWithItsReporter() {
        story("2026-11-22", "Puka Nacua is Expected to be Healthy Ahead of the 2027 Season",
                "Los Angeles Rams wide receiver Puka Nacua (knee) is expected to be fully healthy "
                        + "ahead of the 2027 season, per ESPN's Adam Schefter.");

        assertThat(about("Puka Nacua").healthy()).contains(by("Adam Schefter"));
    }

    @Test
    void oldNewsIsForgotten() {
        story("2026-09-01", "Bucky Irving Considering Retirement", "Irving might retire.");

        assertThat(about("Bucky Irving")).isEqualTo(new PlayerNews(Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nacua Reacts After Rams Sign Davante Adams to New Deal",
            "Rams Sign Davante Adams to New Deal, Keep Nacua", "Davante Adams Signs New Deal",
            "Puka Nacua on Davante Adams: Rams Signed Him to New Deal",
            "Davante Adams Signs New Deal With Rams, Joins Nacua",
            "Nacua Happy as Rams Place Franchise Tag on Davante Adams"})
    void aTeammatesDealIsNotHis(String headline) {
        story("2026-12-20", headline, "He signed his deal.");

        assertThat(about("Puka Nacua").newDeal()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Puka Nacua Signs Four-Year, $120 Million Extension",
            "Nacua, Rams Agree to Four-Year Deal", "Rams Agree to Terms With Puka Nacua",
            "Rams, Puka Nacua Agree to Contract Extension",
            "Rams Sign Puka Nacua to Four-Year Contract Extension",
            "Puka Nacua Agrees to Terms With Rams", "Puka Nacua Lands Record Deal"})
    void aSignedDealIsNewWhoeverTheHeadlineLeadsWith(String headline) {
        story("2026-12-20", headline, "It is done.");

        assertThat(about("Puka Nacua").newDeal()).isPresent();
    }

    @Test
    void playingOnATagIsNotAReportOfAnother() {
        story("2026-12-20", "Puka Nacua Set to Play", "Nacua, who is playing this season on the "
                + "franchise tag, is expected to play Sunday, according to Todd Archer of ESPN.");

        assertThat(about("Puka Nacua").tag()).isEmpty();
    }

    @Test
    void personalReasonsAndAnInjuryInDifferentStoriesAreNotOneAbsence() {
        story("2026-12-27", "Puka Nacua Tears ACL", "Nacua is not expected to return this season "
                + "after tearing his ACL.");
        story("2026-12-16", "Puka Nacua Misses Practice", "Nacua (personal) did not practice "
                + "after the birth of his son.");
        story("2026-12-15", "Puka Nacua Scores", "Nacua was flagged for a personal foul.");

        assertThat(about("Puka Nacua").inDoubt()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nacua is expected to be healthy for the start of the 2026 season.",
            "Nacua should be ready in 2027 but may miss the start of next season."})
    void healthyForThisSeasonOrLateForTheNextIsNotHealthyForIt(String sentence) {
        story("2026-09-05", "Puka Nacua's Knee", sentence);

        assertThat(about("Puka Nacua").healthy()).isEmpty();
    }

    @Test
    void aPlayerReportingToCampIsNotAReporter() {
        assertThat(Report.in("Puka Nacua reported to the facility Monday.").reporter()).isEmpty();
    }
}
