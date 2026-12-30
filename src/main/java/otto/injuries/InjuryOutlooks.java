package otto.injuries;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import org.springframework.stereotype.Component;

import otto.decisions.Pickups;
import otto.decisions.RosterPlans;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerHealth;
import otto.injuries.HoldWording.Carryover;
import otto.injuries.HoldWording.Owner;
import otto.injuries.HoldWording.SeasonLeft;
import otto.injuries.HoldWording.Situation;
import otto.injuries.HoldWording.Spot;
import otto.league.LeagueWeek;
import otto.lineup.GameWeek;
import otto.snapshot.RosterSnapshot;

/**
 * Answers what a player's injury means for the user: whether he plays this
 * week, or whether he is worth a roster spot until he is back.
 */
@Component
public class InjuryOutlooks {

    private final QuestionableStarters starters;
    private final Doubts doubts;
    private final SidelinedPlayers sidelined;

    InjuryOutlooks(QuestionableStarters starters, Doubts doubts, SidelinedPlayers sidelined) {
        this.starters = starters;
        this.doubts = doubts;
        this.sidelined = sidelined;
    }

    /**
     * Returns the answer about one player; empty when he isn't hurt, or it
     * isn't a week of the regular season.
     *
     * <p>Side effects: storage reads, and one live read of his news when he is out.
     */
    public Optional<InjuryNote> about(DirectoryPlayer player, LeagueWeek league, Instant now) {
        if (league.week().weekNumber().isEmpty()) {
            return Optional.empty();
        }
        int week = league.week().weekNumber().getAsInt();
        if ((player.health() == PlayerHealth.QUESTIONABLE
                || player.health() == PlayerHealth.DOUBTFUL) && kickedOff(player, league, now)) {
            return Optional.of(InjuryWording.alreadyKickedOff(player.playerId(),
                    player.fullName()));
        }
        return switch (player.health()) {
            case QUESTIONABLE -> Optional.of(asStarter(player, league, now)
                    .orElseGet(() -> InjuryWording.willHePlay(doubts.about(player.playerId(),
                            player.fullName(), player.team(), week))));
            case DOUBTFUL -> Optional.of(InjuryWording.doubtful(player.playerId(),
                    player.fullName(), player.injury().flatMap(InjuryNames::bodyPart)
                            .map(InjuryNames::withArticle)));
            case OUT, IR, PUP -> Optional.of(hold(player, league, week, now));
            case ACTIVE, PROBABLE, UNKNOWN, NOT_ACTIVE, DID_NOT_REPORT, SUSPENDED ->
                    Optional.empty();
        };
    }

    private Optional<InjuryNote> asStarter(DirectoryPlayer player, LeagueWeek league,
            Instant now) {
        return league.userRoster().stream()
                .flatMap(roster -> starters.notes(league, roster, roster.starters(), now).stream())
                .filter(note -> note.playerId().equals(player.playerId()))
                .findFirst();
    }

    private InjuryNote hold(DirectoryPlayer player, LeagueWeek league, int week, Instant now) {
        String playerId = player.playerId();
        Optional<RosterSnapshot> user = league.userRoster();
        Owner owner = user.filter(roster -> holds(roster, playerId)).map(_ -> Owner.USER)
                .orElseGet(() -> league.rosters().stream().anyMatch(each -> holds(each, playerId))
                        ? Owner.ANOTHER_TEAM : Owner.NOBODY);
        Carryover carryover = league.league().rules().format().map(format -> switch (format) {
            case REDRAFT -> Carryover.NONE;
            case KEEPER -> Carryover.SOME;
            case DYNASTY -> Carryover.ALL;
        }).orElse(Carryover.SOME);
        Spot spot = user.map(roster -> spot(player, roster, league, now)).orElse(Spot.NO_IR);
        boolean full = user.filter(roster -> league.league().activeRosterSpots()
                <= roster.activePlayerCount()).isPresent();
        return HoldWording.write(sidelined.read(player, league, week),
                new Situation(owner, carryover, spot, full,
                        seasonLeft(week, league.lastPlayoffWeek().orElse(GameWeek.LAST_NFL_WEEK))));
    }

    private static SeasonLeft seasonLeft(int week, int last) {
        return week < last ? SeasonLeft.MORE_WEEKS
                : week == last ? SeasonLeft.THIS_WEEK : SeasonLeft.NOTHING;
    }

    private static boolean kickedOff(DirectoryPlayer player, LeagueWeek league, Instant now) {
        return league.week().games().map(games -> games.locked(player.team(), now)).orElse(false);
    }

    private static Spot spot(DirectoryPlayer player, RosterSnapshot roster, LeagueWeek league,
            Instant now) {
        if (roster.reserve().contains(player.playerId())) {
            return Spot.ON_IR;
        }
        if (roster.taxi().contains(player.playerId())) {
            return Spot.ON_TAXI;
        }
        if (kickedOff(player, league, now)) {
            return Spot.LOCKED;
        }
        boolean open = RosterPlans.forStatusChange(league.league(), roster, league.week(), now,
                        new RosterPlans.DecisionSubject(player.playerId(), player.health(), true,
                                new Pickups.None("this is only about where he goes"),
                                Optional.empty()),
                        UnaryOperator.identity())
                .legal().stream().anyMatch(plan -> plan.id().equals(RosterPlans.MOVE_TO_IR));
        return open ? Spot.IR_OPEN : Spot.NO_IR;
    }

    private static boolean holds(RosterSnapshot roster, String playerId) {
        return List.of(roster.players(), roster.reserve(), roster.taxi()).stream()
                .anyMatch(players -> players.contains(playerId));
    }
}
