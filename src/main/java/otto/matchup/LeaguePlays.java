package otto.matchup;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import otto.nflverse.FtnCharting;
import otto.nflverse.PlayByPlay;

/**
 * Every team's dropbacks and designed runs on both sides of the ball over a
 * span of weeks, each play-by-play row joined to FTN's charting of it on game
 * and play id.
 *
 * @param weeks the weeks the plays were run in; null when there are none
 * @param offenses the plays each offense ran, by Sleeper team code
 * @param defenses the plays each defense faced, by Sleeper team code
 */
public record LeaguePlays(Ranking.Weeks weeks, Map<String, TeamPlays> offenses,
        Map<String, TeamPlays> defenses) {

    public LeaguePlays {
        offenses = Map.copyOf(offenses);
        defenses = Map.copyOf(defenses);
    }

    private record PlayKey(String gameId, String playId) {
    }

    /**
     * Joins the plays of the span.
     *
     * @param charting FTN's charting; one of another season is left out,
     *        as it is before the season's first game
     */
    static LeaguePlays of(PlayByPlay playByPlay, Optional<FtnCharting> charting, WeekSpan span) {
        Map<PlayKey, FtnCharting.Snap> snaps = new HashMap<>();
        charting.filter(held -> held.season().equals(playByPlay.season())).ifPresent(held ->
                held.games().forEach(game -> game.snaps().forEach(snap ->
                        snaps.put(new PlayKey(game.gameId(), snap.playId()), snap))));
        Map<String, List<TeamPlays.Pass>> thrown = new TreeMap<>();
        Map<String, List<TeamPlays.Pass>> faced = new TreeMap<>();
        Set<PlayKey> dropbacks = new HashSet<>();
        for (PlayByPlay.Dropback play : playByPlay.dropbacks()) {
            PlayKey key = new PlayKey(play.gameId(), play.playId());
            dropbacks.add(key);
            if (span.contains(play.week())) {
                TeamPlays.Pass pass = new TeamPlays.Pass(play, snaps.get(key));
                add(thrown, play.offense(), pass);
                add(faced, play.defense(), pass);
            }
        }
        Map<String, List<TeamPlays.Run>> ran = new TreeMap<>();
        Map<String, List<TeamPlays.Run>> stopped = new TreeMap<>();
        for (PlayByPlay.Opportunity play : playByPlay.rows()) {
            PlayKey key = new PlayKey(play.gameId(), play.playId());
            if (play.kind() == PlayByPlay.Kind.CARRY && span.contains(play.week())
                    && !dropbacks.contains(key)) {
                TeamPlays.Run run = new TeamPlays.Run(play, snaps.get(key));
                add(ran, play.team(), run);
                add(stopped, play.defense(), run);
            }
        }
        var weeks = playByPlay.dropbacks().stream().mapToInt(PlayByPlay.Dropback::week)
                .filter(span::contains).summaryStatistics();
        return new LeaguePlays(weeks.getCount() == 0 ? null
                : new Ranking.Weeks(playByPlay.season(), playByPlay.priorSeasonFinal(),
                        weeks.getMin(), weeks.getMax()),
                byTeam(thrown, ran), byTeam(faced, stopped));
    }

    /** Returns every team's plays on one side of the ball, by Sleeper team code. */
    public Map<String, TeamPlays> side(TeamStat.Side side) {
        return side == TeamStat.Side.OFFENSE ? offenses : defenses;
    }

    /** Returns every team's plays together, for a league average. */
    public TeamPlays league() {
        Collection<TeamPlays> teams = offenses.values();
        return new TeamPlays(teams.stream().flatMap(team -> team.passes().stream()).toList(),
                teams.stream().flatMap(team -> team.runs().stream()).toList());
    }

    private static <T> void add(Map<String, List<T>> byTeam, String team, T play) {
        byTeam.computeIfAbsent(team, ignored -> new ArrayList<>()).add(play);
    }

    private static Map<String, TeamPlays> byTeam(Map<String, List<TeamPlays.Pass>> passes,
            Map<String, List<TeamPlays.Run>> runs) {
        return Stream.concat(passes.keySet().stream(), runs.keySet().stream()).distinct()
                .collect(Collectors.toMap(team -> team, team -> new TeamPlays(
                        passes.getOrDefault(team, List.of()), runs.getOrDefault(team, List.of()))));
    }
}
