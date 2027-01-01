package otto.sleeper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import otto.harness.WireSeamTest;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Every pick is walked one by one, so a size no draft has must never get that far. */
class UpcomingDraftSizeTest extends WireSeamTest {

    @Autowired
    private SleeperDrafts drafts;

    private SourceResult<?> sized(int teams, int rounds) {
        sleeper.stubFor(get(urlPathEqualTo("/v1/league/77/drafts"))
                .willReturn(okJson("[{\"draft_id\": \"5\", \"season\": \"2027\"}]")));
        sleeper.stubFor(get(urlPathEqualTo("/v1/draft/5")).willReturn(okJson("""
                {"season": "2027", "type": "linear", "settings": {"teams": %d, "rounds": %d}}
                """.formatted(teams, rounds))));
        sleeper.stubFor(get(urlPathEqualTo("/v1/draft/5/traded_picks")).willReturn(okJson("[]")));
        sleeper.stubFor(get(urlPathEqualTo("/v1/draft/5/picks")).willReturn(okJson("[]")));
        return drafts.upcoming("77");
    }

    @Test
    void aDraftOfARealSizeIsRead() {
        assertThat(sized(32, 60)).isInstanceOf(SourceResult.Ok.class);
    }

    @Test
    void anImpossibleNumberOfTeamsOrRoundsIsDrift() {
        assertThat(sized(46_341, 4)).isInstanceOf(SourceResult.Unavailable.class);
        assertThat(sized(12, 46_340)).isInstanceOf(SourceResult.Unavailable.class);
    }
}
