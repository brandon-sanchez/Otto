package otto.research;

import java.util.Optional;

import otto.nflverse.InjuryReports.Practice;

/**
 * What a team's own final injury report says about a Questionable player.
 *
 * @param injury the injury as the team lists it; empty when it lists none
 * @param lastPractice how much he practiced on the last day the team
 *        reported; empty when it reported none
 */
public record TeamInjuryListing(Optional<String> injury, Optional<Practice> lastPractice) {

    /**
     * Returns the listing of a player his team called Questionable for one
     * regular-season week. Empty until the team's final report is read, and
     * when that report calls him anything else.
     *
     * @param team the Sleeper abbreviation of the team he plays for, null when he has none
     */
    public static Optional<TeamInjuryListing> questionable(PlayerResearch research, String team,
            int week) {
        return Optional.ofNullable(team).map(OfficialTeams.all()::get)
                .flatMap(official -> research.byStoryKey("%s:%s".formatted(official.host(),
                        TeamRun.injuryReportId("REG-" + week))))
                .filter(TeamFact::saysQuestionable)
                .map(item -> new TeamInjuryListing(TeamFact.injuryIn(item.detail()),
                        TeamFact.lastPracticeIn(item.detail())));
    }
}
