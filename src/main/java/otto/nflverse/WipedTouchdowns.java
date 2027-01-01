package otto.nflverse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import otto.nflverse.PlayByPlay.Kind;
import otto.nflverse.PlayByPlay.WipedTouchdown;

import static otto.nflverse.FeedRows.blankOrNa;

/**
 * Finds the touchdowns a penalty on the scoring team took back.
 *
 * <p>nflverse leaves the players off a play that didn't count, so the scorer's name
 * comes from the play's description and is matched to the ids his team's other plays
 * give. A name two teammates share is left out rather than guessed. Kick returns
 * are left out, and so is a play with a penalty on each team.
 */
final class WipedTouchdowns {

    static final Set<String> COLUMNS = Set.of("desc", "posteam", "penalty_team", "fixed_drive",
            "td_player_id", "pass_touchdown", "passer_player_name", "receiver_player_name", "rusher_player_name");

    private static final Set<String> PLAYS = Set.of("pass", "run", "no_play");
    private static final String NAME = "\\d+-([^\\d\\s]\\S*)";
    private static final Pattern CAUGHT = Pattern.compile(NAME + " pass [a-z ]*to " + NAME
            + " for (-?\\d+) yards?, TOUCHDOWN NULLIFIED");
    private static final Pattern RUN = Pattern.compile("^(?:\\([^)]*\\) )*" + NAME
            + " [a-z ]+ for (-?\\d+) yards?, TOUCHDOWN NULLIFIED");
    private static final String SHARED = "";

    private final Map<Teammate, String> ids = new HashMap<>();
    private final List<Found> wiped = new ArrayList<>();
    private final Map<Drive, List<Scored>> scored = new HashMap<>();

    private record Teammate(String team, String name) {
    }

    private record Drive(String gameId, String number) {
    }

    private record Scored(int playId, String gsisId, String passerId) {

        boolean by(String player) {
            return gsisId.equals(player) || player.equals(passerId);
        }
    }

    private record Found(Csv.Row row, Kind kind, String passer, String scorer, int yards) {
    }

    void see(Csv.Row row) {
        for (String role : List.of("passer", "receiver", "rusher")) {
            String gsisId = row.text(role + "_player_id");
            String name = row.text(role + "_player_name");
            if (!blankOrNa(gsisId) && !blankOrNa(name)) {
                ids.merge(new Teammate(row.text("posteam"), name), gsisId,
                        (known, seen) -> known.equals(seen) ? known : SHARED);
            }
        }
        if (!blankOrNa(row.text("td_player_id"))) {
            boolean thrown = row.integer("pass_touchdown") == 1;
            scored.computeIfAbsent(drive(row), drive -> new ArrayList<>())
                    .add(new Scored(row.integer("play_id"), row.text("td_player_id"),
                            thrown ? row.text("passer_player_id") : null));
        }
        if (PLAYS.contains(row.text("play_type"))
                && row.text("posteam").equals(row.text("penalty_team"))) {
            find(row).ifPresent(wiped::add);
        }
    }

    private static Optional<Found> find(Csv.Row row) {
        String description = row.text("desc");
        Matcher caught = CAUGHT.matcher(description);
        if (caught.find()) {
            return Optional.of(new Found(row, Kind.TARGET, caught.group(1), caught.group(2),
                    Integer.parseInt(caught.group(3))));
        }
        Matcher run = RUN.matcher(description);
        return run.find() ? Optional.of(new Found(row, Kind.CARRY, null, run.group(1),
                Integer.parseInt(run.group(2)))) : Optional.empty();
    }

    List<WipedTouchdown> found() {
        return wiped.stream().flatMap(found -> resolve(found).stream()).toList();
    }

    private Optional<WipedTouchdown> resolve(Found found) {
        Csv.Row row = found.row();
        String scorer = id(row, found.scorer());
        if (scorer == null) {
            return Optional.empty();
        }
        String passer = found.passer() == null ? null : id(row, found.passer());
        String role = found.kind() == Kind.TARGET ? "receiver" : "rusher";
        String yards = found.kind() == Kind.TARGET ? "receiving_yards" : "rushing_yards";
        Integer kept = scorer.equals(row.text(role + "_player_id"))
                ? PlayByPlayFeed.optionalInteger(row, yards) : null;
        return Optional.of(new WipedTouchdown(row.text("game_id"), row.text("play_id"),
                row.integer("week"), NflTeams.normalize(row.text("posteam")), found.kind(),
                passer, scorer, found.yards(), kept,
                kept != null && row.integer("first_down") == 1,
                scoredLater(row, scorer), passer != null && scoredLater(row, passer)));
    }

    private boolean scoredLater(Csv.Row row, String player) {
        int playId = row.integer("play_id");
        return scored.getOrDefault(drive(row), List.of()).stream()
                .anyMatch(later -> later.playId() > playId && later.by(player));
    }

    private String id(Csv.Row row, String name) {
        String gsisId = ids.get(new Teammate(row.text("posteam"), name));
        return SHARED.equals(gsisId) ? null : gsisId;
    }

    private static Drive drive(Csv.Row row) {
        return new Drive(row.text("game_id"), row.text("fixed_drive"));
    }
}
