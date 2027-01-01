package otto.nflverse;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Each skill player's role in each regular-season game, joined from every
 * stored usage source: weekly stats, snap counts, play-by-play, FTN
 * charting and ffopportunity, plus the player register for age and
 * draft capital. Players are keyed by gsis id, and the register
 * joins in the snap counts, which are kept by PFR id.
 *
 * <p>Each part of a {@link Game} is null when its source does not hold
 * the player's team in that week, and a zero only when the source holds
 * the week and lists nothing for him. A missing week is never a quiet
 * week. Sources stored for another season than the weekly stats are
 * left out whole, so a game never mixes two seasons.
 *
 * <p>Each call to {@link #from} reads the store afresh; an instance is a
 * snapshot that does not follow later downloads.
 */
public final class PlayerUsage {

    private static final double CHARTED_SHARE_OF_CATCHES = 0.5;

    private final String season;
    private final boolean priorSeasonFinal;
    private final Map<String, List<Game>> gamesByPlayer;
    private final Map<String, Players.Player> profiles;

    private PlayerUsage(String season, boolean priorSeasonFinal,
            Map<String, List<Game>> gamesByPlayer, Map<String, Players.Player> profiles) {
        this.season = season;
        this.priorSeasonFinal = priorSeasonFinal;
        this.gamesByPlayer = gamesByPlayer;
        this.profiles = profiles;
    }

    /**
     * One player's role in one game.
     *
     * @param position his position as the source that named him wrote it
     * @param team his team that week, in Sleeper's codes
     * @param snaps null when the snap counts do not hold his game
     * @param volume null when the weekly stats do not hold his team's week
     * @param receiving null when the weekly stats have no line for him
     * @param opportunities null when the play-by-play does not hold his game
     * @param formations null when FTN has not charted his game or the
     *        play-by-play does not hold it
     * @param expected null when ffopportunity does not hold his team's week
     * @param passing null when the play-by-play does not hold his game's EPA
     * @param bigPlays null when the play-by-play does not hold his game's detail
     * @param situations null when the play-by-play does not hold his game's detail
     * @param targeted the passes thrown to him, or null when FTN has not
     *        charted his game or the play-by-play does not hold it
     * @param thrown the passes he threw to a receiver, or null as {@code targeted} is
     */
    public record Game(String gsisId, String player, String position, String team, int week,
            Snaps snaps, Volume volume, Receiving receiving, Opportunities opportunities,
            Formations formations, Expected expected, Passing passing, BigPlays bigPlays,
            Situations situations, Passes targeted, Passes thrown) {
    }

    /**
     * @param offenseSnaps the offensive snaps he played
     * @param share his share of his team's offensive snaps, from 0 to 1
     */
    public record Snaps(int offenseSnaps, double share) {
    }

    /**
     * His targets and carries against his team's.
     *
     * @param targetShare nflverse's own target share, or null when the
     *        file left it out
     * @param carryShare carries divided by {@code teamCarries}, or null
     *        when his team ran no carries
     */
    public record Volume(int targets, int teamTargets, Double targetShare, int carries,
            int teamCarries, Double carryShare) {
    }

    /**
     * nflverse's receiving efficiency columns; each is null when the file
     * left it blank, as it does for a player with no air yards.
     * {@link WeeklyStats.Usage} says what each one measures.
     */
    public record Receiving(Double airYardsShare, Double wopr, Double racr,
            Double receivingEpa) {
    }

    /**
     * Where his work came, from the play-by-play.
     *
     * @param redZoneTargets targets on plays snapped at or inside the opponent's 20
     * @param redZoneCarries carries on plays snapped at or inside the opponent's 20
     * @param endZoneTargets targets thrown at least as far as the goal line
     * @param firstReadTargets targets on which FTN charted him as the
     *        quarterback's first read, or null when FTN has not charted the game
     * @param airYards the air yards of his targets, summed over those the
     *        play-by-play gives a distance; a throw behind the line counts
     *        against it
     */
    public record Opportunities(int redZoneTargets, int redZoneCarries, int endZoneTargets,
            Integer firstReadTargets, int airYards) {
    }

    /**
     * His work by how the play looked, from FTN's charting of the
     * play-by-play's targets and carries.
     *
     * @param playActionTargets his targets on play action
     * @param teamPlayActionTargets his team's targets on play action
     * @param underCenterCarries his carries with the quarterback under center
     * @param teamUnderCenterCarries his team's carries from under center
     * @param loadedBoxCarries his carries against eight or more defenders in the box
     * @param otherCarries his carries against a lighter box; a carry whose
     *        box FTN did not count is in neither
     */
    public record Formations(int playActionTargets, int teamPlayActionTargets,
            int underCenterCarries, int teamUnderCenterCarries, int loadedBoxCarries,
            int loadedBoxYards, int otherCarries, int otherYards) {
    }

    /**
     * Passes in one or several charted games, by whether FTN judged that they
     * could be caught.
     *
     * @param passes how many there were, two-point tries left out
     * @param catchable the ones that could be caught, counting every one that was
     * @param dropped the catchable ones the receiver should have caught and didn't
     * @param contested the ones a defender was close enough to challenge
     * @param rated the catches nflverse gave an expected gain
     * @param yardsOverExpected the yards gained after those catches less the
     *        yards nflverse expected
     */
    public record Passes(int passes, int catchable, int caught, int dropped, int contested,
            int rated, double yardsOverExpected) {

        static final Passes NONE = new Passes(0, 0, 0, 0, 0, 0, 0.0);

        /** Returns both sums as one. */
        public Passes plus(Passes other) {
            return new Passes(passes + other.passes, catchable + other.catchable,
                    caught + other.caught, dropped + other.dropped,
                    contested + other.contested, rated + other.rated,
                    yardsOverExpected + other.yardsOverExpected);
        }

        /** Returns the share that could be caught, from 0 to 1; NaN with no passes. */
        public double catchableShare() {
            return (double) catchable / passes;
        }

        /** Returns the passes over all the games FTN has charted, the rest left out. */
        public static Passes over(Collection<Game> games, Function<Game, Passes> side) {
            return games.stream().map(side).filter(Objects::nonNull).reduce(NONE, Passes::plus);
        }
    }

    /**
     * What he scored beside what his opportunities were worth, under
     * ffopportunity's full-PPR scoring. Each is null when the file left it
     * blank; all four are zero when he had no opportunity in a week the
     * file holds.
     */
    public record Expected(Double touchdowns, Double expectedTouchdowns, Double fantasyPoints,
            Double expectedFantasyPoints) {

        static final Expected NONE = new Expected(0.0, 0.0, 0.0, 0.0);
    }

    /**
     * Builds the usage from what the store holds.
     *
     * @return empty when no weekly stats are stored, since they name the
     *         season every other source is checked against
     */
    public static Optional<PlayerUsage> from(NflverseStore store) {
        Optional<WeeklyStats> stats = store.weeklyStats();
        if (stats.isEmpty()) {
            return Optional.empty();
        }
        String season = stats.get().season();
        Map<String, Players.Player> profiles = store.players()
                .map(players -> players.rows().stream()
                        .collect(Collectors.toMap(Players.Player::gsisId, Function.identity(),
                                (first, second) -> first)))
                .orElse(Map.of());
        Builder builder = new Builder(stats.get(), profiles,
                store.players().map(Players::byPfrId).orElse(Map.of()));
        store.snapCounts().filter(feed -> feed.season().equals(season)).ifPresent(builder::snaps);
        store.playByPlay().filter(feed -> feed.season().equals(season)).ifPresent(pbp -> {
            builder.passing(pbp);
            builder.playDetail(pbp);
            Optional<FtnCharting> ftn = store.ftnCharting()
                    .filter(feed -> feed.season().equals(season));
            builder.opportunities(pbp, ftn);
            ftn.ifPresent(charting -> builder.passes(pbp, charting));
        });
        store.expectedPoints().filter(feed -> feed.season().equals(season))
                .ifPresent(builder::expected);
        return Optional.of(new PlayerUsage(season, stats.get().priorSeasonFinal(),
                builder.build(), Map.copyOf(profiles)));
    }

    /** The season every game here belongs to. */
    public String season() {
        return season;
    }

    /** True when {@link #season()} is last season's final record, before any game this season. */
    public boolean priorSeasonFinal() {
        return priorSeasonFinal;
    }

    /** Returns the gsis id of every player any source lists. */
    public Set<String> playerIds() {
        return gamesByPlayer.keySet();
    }

    /** Returns one player's games, oldest first; empty when no source lists him. */
    public List<Game> games(String gsisId) {
        return gamesByPlayer.getOrDefault(gsisId, List.of());
    }

    /**
     * Returns false when nflverse lists the player at a position other than
     * QB, RB, WR or TE, as it does a two-way cornerback. His games without a
     * target or carry are then missing here, so a missing week says nothing
     * about whether he played.
     */
    public boolean listsEveryGameOf(String gsisId) {
        return profiles.isEmpty() || profiles.containsKey(gsisId);
    }

    /** Returns every player one team used in one week, in gsis-id order. */
    public List<Game> team(String team, int week) {
        return gamesByPlayer.values().stream()
                .flatMap(List::stream)
                .filter(game -> game.team().equals(team) && game.week() == week)
                .sorted(Comparator.comparing(Game::gsisId))
                .toList();
    }

    /** Returns a player's birth date, draft capital and other ids, from the register. */
    public Optional<Players.Player> profile(String gsisId) {
        return Optional.ofNullable(profiles.get(gsisId));
    }

    private static final class Builder {

        private final Map<Key, Pending> games = new HashMap<>();
        private final Set<TeamWeek> statsHeld;
        private final Map<TeamWeek, Totals> teamTotals = new HashMap<>();
        private final Map<String, Players.Player> byPfr;
        private final Map<String, Players.Player> profiles;

        Builder(WeeklyStats stats, Map<String, Players.Player> profiles,
                Map<String, Players.Player> byPfr) {
            this.profiles = profiles;
            this.byPfr = byPfr;
            this.statsHeld = heldTeamWeeks(stats.coverage());
            for (WeeklyStats.StatLine line : stats.rows()) {
                WeeklyStats.Usage usage = line.usage();
                teamTotals.putIfAbsent(new TeamWeek(line.team(), line.week()),
                        new Totals(usage.teamTargets(), usage.teamCarries()));
                Pending game = pending(line.gsisId(), line.week(), line.team());
                game.player = line.player();
                game.position = line.position();
                game.volume = new Volume(stat(line, "rec_tgt"), usage.teamTargets(),
                        usage.targetShare(), stat(line, "rush_att"), usage.teamCarries(),
                        usage.carryShare());
                game.receiving = new Receiving(usage.airYardsShare(), usage.wopr(),
                        usage.racr(), usage.receivingEpa());
            }
        }

        void snaps(SnapCounts snaps) {
            for (SnapCounts.SnapLine line : snaps.rows()) {
                Players.Player player = byPfr.get(line.pfrId());
                if (player == null) {
                    continue;
                }
                String gsisId = player.gsisId();
                Pending game = pending(gsisId, line.week(), line.team());
                if (game.position == null) {
                    game.position = line.position();
                }
                game.snaps = new Snaps(line.offenseSnaps(), line.offensePct());
            }
        }

        void opportunities(PlayByPlay pbp, Optional<FtnCharting> ftn) {
            Map<TeamWeek, String> gameIds = new HashMap<>();
            for (PlayByPlay.Dropback play : pbp.dropbacks()) {
                gameIds.putIfAbsent(new TeamWeek(play.offense(), play.week()), play.gameId());
                gameIds.putIfAbsent(new TeamWeek(play.defense(), play.week()), play.gameId());
            }
            for (PlayByPlay.Opportunity play : pbp.rows()) {
                gameIds.putIfAbsent(new TeamWeek(play.team(), play.week()), play.gameId());
                gameIds.putIfAbsent(new TeamWeek(play.defense(), play.week()), play.gameId());
            }
            Set<String> charted = ftn.map(PlayerUsage::chartedGames).orElse(Set.of());
            Set<PlayKey> firstReads = ftn.map(PlayerUsage::firstReads).orElse(Set.of());
            Map<PlayKey, FtnCharting.Snap> snaps = ftn.map(PlayerUsage::snaps).orElse(Map.of());
            Set<String> gamesWithSnaps = ftn.stream()
                    .flatMap(charting -> charting.games().stream())
                    .map(FtnCharting.Game::gameId)
                    .collect(Collectors.toSet());
            Map<TeamWeek, FormationTally> teamFormations = new HashMap<>();
            Map<Key, Tally> tallies = new HashMap<>();
            for (PlayByPlay.Opportunity play : pbp.rows()) {
                Tally tally = tallies.computeIfAbsent(new Key(play.gsisId(), play.week()),
                        key -> new Tally(play.team()));
                PlayKey playKey = new PlayKey(play.gameId(), play.playId());
                tally.add(play, firstReads.contains(playKey));
                FtnCharting.Snap snap = snaps.get(playKey);
                if (snap != null) {
                    tally.formations.add(play, snap);
                    teamFormations.computeIfAbsent(new TeamWeek(play.team(), play.week()),
                            ignored -> new FormationTally()).add(play, snap);
                }
            }
            tallies.forEach((key, tally) -> pending(key.gsisId(), key.week(), tally.team));
            games.forEach((key, game) -> {
                String gameId = gameIds.get(new TeamWeek(game.team, key.week()));
                if (gameId != null) {
                    Tally tally = tallies.getOrDefault(key, new Tally(game.team));
                    game.opportunities = tally.opportunities(charted.contains(gameId));
                    if (gamesWithSnaps.contains(gameId)) {
                        game.formations = tally.formations.formations(teamFormations.getOrDefault(
                                new TeamWeek(game.team, key.week()), new FormationTally()));
                    }
                }
            });
        }

        /**
         * A caught pass could be caught, so a game where FTN marks few of its
         * catches catchable is one it lists but hasn't charted.
         */
        void passes(PlayByPlay pbp, FtnCharting ftn) {
            Map<PlayKey, String> passers = new HashMap<>();
            pbp.dropbacks().stream().filter(play -> play.passerId() != null).forEach(play ->
                    passers.put(new PlayKey(play.gameId(), play.playId()), play.passerId()));
            Map<String, List<PlayByPlay.Opportunity>> targets = pbp.rows().stream()
                    .filter(play -> play.kind() == PlayByPlay.Kind.TARGET)
                    .collect(Collectors.groupingBy(PlayByPlay.Opportunity::gameId));
            Set<TeamWeek> charted = new HashSet<>();
            Map<Key, Passes> targeted = new HashMap<>();
            Map<Key, Passes> thrown = new HashMap<>();
            for (FtnCharting.Throws game : ftn.throwsByGame()) {
                List<PlayByPlay.Opportunity> plays = targets.getOrDefault(game.gameId(), List.of());
                Judged judged = new Judged(Set.copyOf(game.catchable()), Set.copyOf(game.dropped()),
                        Set.copyOf(game.contested()));
                Passes all = plays.stream().map(judged::passes).reduce(Passes.NONE, Passes::plus);
                long catchableCatches = plays.stream().filter(play -> play.yards() != null
                        && judged.catchable().contains(play.playId())).count();
                if (all.caught() == 0
                        || catchableCatches < CHARTED_SHARE_OF_CATCHES * all.caught()) {
                    continue;
                }
                for (PlayByPlay.Opportunity play : plays) {
                    charted.add(new TeamWeek(play.team(), play.week()));
                    charted.add(new TeamWeek(play.defense(), play.week()));
                    Passes one = judged.passes(play);
                    targeted.merge(new Key(play.gsisId(), play.week()), one, Passes::plus);
                    String passer = passers.get(new PlayKey(play.gameId(), play.playId()));
                    if (passer != null) {
                        thrown.merge(new Key(passer, play.week()), one, Passes::plus);
                    }
                }
            }
            games.forEach((key, game) -> {
                if (charted.contains(new TeamWeek(game.team, key.week()))) {
                    game.targeted = targeted.getOrDefault(key, Passes.NONE);
                    game.thrown = thrown.getOrDefault(key, Passes.NONE);
                }
            });
        }

        void passing(PlayByPlay pbp) {
            Set<TeamWeek> held = new HashSet<>();
            Map<Key, Passing> passers = new HashMap<>();
            for (PlayByPlay.Dropback play : pbp.dropbacks()) {
                if (play.epa() == null) {
                    continue;
                }
                held.add(new TeamWeek(play.offense(), play.week()));
                if (play.passerId() != null) {
                    passers.merge(new Key(play.passerId(), play.week()), Passing.of(play),
                            Passing::plus);
                    pending(play.passerId(), play.week(), play.offense());
                }
            }
            games.forEach((key, game) -> {
                if (held.contains(new TeamWeek(game.team, key.week()))) {
                    game.passing = passers.getOrDefault(key, Passing.NONE);
                }
            });
        }

        void playDetail(PlayByPlay pbp) {
            Map<Key, BigPlays> bigPlays = new HashMap<>();
            Map<Key, Situations> situations = new HashMap<>();
            Map<TeamWeek, Situations> teams = new HashMap<>();
            for (PlayByPlay.Opportunity play : pbp.rows()) {
                if (play.down() == null) {
                    continue;
                }
                Key key = new Key(play.gsisId(), play.week());
                pending(play.gsisId(), play.week(), play.team());
                bigPlays.merge(key, BigPlays.of(play), BigPlays::plus);
                situations.merge(key, Situations.of(play), Situations::plus);
                teams.merge(new TeamWeek(play.team(), play.week()), Situations.of(play),
                        Situations::plus);
            }
            games.forEach((key, game) -> {
                Situations team = teams.get(new TeamWeek(game.team, key.week()));
                if (team != null) {
                    game.bigPlays = bigPlays.getOrDefault(key, BigPlays.NONE);
                    game.situations = situations.getOrDefault(key, Situations.NONE).outOf(team);
                }
            });
        }

        void expected(ExpectedPoints expected) {
            Set<TeamWeek> held = heldTeamWeeks(expected.coverage());
            for (Pending game : games.values()) {
                if (held.contains(new TeamWeek(game.team, game.week))) {
                    game.expected = Expected.NONE;
                }
            }
            for (ExpectedPoints.Line line : expected.rows()) {
                Pending game = pending(line.gsisId(), line.week(), line.team());
                if (game.position == null) {
                    game.position = line.position();
                }
                game.expected = new Expected(line.touchdowns(), line.expectedTouchdowns(),
                        line.fantasyPoints(), line.expectedFantasyPoints());
            }
        }

        Map<String, List<Game>> build() {
            Map<String, List<Game>> byPlayer = new HashMap<>();
            games.values().stream()
                    .sorted(Comparator.comparingInt((Pending game) -> game.week))
                    .forEach(game -> byPlayer.computeIfAbsent(game.gsisId,
                            ignored -> new ArrayList<>()).add(game.toGame()));
            return byPlayer.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                            entry -> List.copyOf(entry.getValue())));
        }

        private Pending pending(String gsisId, int week, String team) {
            return games.computeIfAbsent(new Key(gsisId, week), key -> {
                Pending game = new Pending(gsisId, week, team);
                Players.Player profile = profiles.get(gsisId);
                if (profile != null) {
                    game.player = profile.name();
                    game.position = profile.position();
                }
                TeamWeek teamWeek = new TeamWeek(team, week);
                if (statsHeld.contains(teamWeek)) {
                    Totals totals = teamTotals.getOrDefault(teamWeek, new Totals(0, 0));
                    game.volume = new Volume(0, totals.targets(), 0.0, 0, totals.carries(),
                            totals.carries() > 0 ? 0.0 : null);
                }
                return game;
            });
        }

        private static int stat(WeeklyStats.StatLine line, String key) {
            return line.stats().getOrDefault(key, 0.0).intValue();
        }

        private static Set<TeamWeek> heldTeamWeeks(Coverage coverage) {
            if (coverage == null) {
                return Set.of();
            }
            return coverage.held().stream()
                    .map(Coverage.UnitRecord::unit)
                    .filter(Coverage.Unit.TeamWeek.class::isInstance)
                    .map(unit -> (Coverage.Unit.TeamWeek) unit)
                    .map(unit -> new TeamWeek(unit.team(), unit.week()))
                    .collect(Collectors.toSet());
        }
    }

    private static Set<PlayKey> firstReads(FtnCharting ftn) {
        return ftn.reads().stream()
                .filter(FtnCharting.Read::firstRead)
                .map(read -> new PlayKey(read.gameId(), read.playId()))
                .collect(Collectors.toSet());
    }

    private static Map<PlayKey, FtnCharting.Snap> snaps(FtnCharting ftn) {
        Map<PlayKey, FtnCharting.Snap> snaps = new HashMap<>();
        ftn.games().forEach(game -> game.snaps().forEach(snap ->
                snaps.put(new PlayKey(game.gameId(), snap.playId()), snap)));
        return snaps;
    }

    private static Set<String> chartedGames(FtnCharting ftn) {
        if (ftn.coverage() == null) {
            return Set.of();
        }
        return ftn.coverage().held().stream()
                .map(Coverage.UnitRecord::unit)
                .filter(Coverage.Unit.Game.class::isInstance)
                .map(unit -> ((Coverage.Unit.Game) unit).gameId())
                .collect(Collectors.toSet());
    }

    private record Key(String gsisId, int week) {
    }

    private record TeamWeek(String team, int week) {
    }

    private record PlayKey(String gameId, String playId) {
    }

    private record Totals(int targets, int carries) {
    }

    private record Judged(Set<String> catchable, Set<String> dropped, Set<String> contested) {

        Passes passes(PlayByPlay.Opportunity play) {
            Double overExpected = play.yardsOverExpectedAfterCatch();
            int caught = play.yards() == null ? 0 : 1;
            return new Passes(1, Math.max(caught, in(catchable, play)), caught,
                    caught == 1 ? 0 : in(dropped, play), in(contested, play),
                    overExpected == null ? 0 : 1,
                    overExpected == null ? 0.0 : overExpected);
        }

        private static int in(Set<String> judged, PlayByPlay.Opportunity play) {
            return judged.contains(play.playId()) ? 1 : 0;
        }
    }

    private static final class FormationTally {

        private int playActionTargets;
        private int underCenterCarries;
        private int loadedBoxCarries;
        private int loadedBoxYards;
        private int otherCarries;
        private int otherYards;

        void add(PlayByPlay.Opportunity play, FtnCharting.Snap snap) {
            if (play.kind() == PlayByPlay.Kind.TARGET) {
                playActionTargets += snap.playAction() ? 1 : 0;
                return;
            }
            underCenterCarries += snap.formation() == FtnCharting.Formation.UNDER_CENTER ? 1 : 0;
            if (snap.box() == null || play.yards() == null) {
                return;
            }
            if (snap.loadedBox()) {
                loadedBoxCarries++;
                loadedBoxYards += play.yards();
            } else {
                otherCarries++;
                otherYards += play.yards();
            }
        }

        Formations formations(FormationTally team) {
            return new Formations(playActionTargets, team.playActionTargets, underCenterCarries,
                    team.underCenterCarries, loadedBoxCarries, loadedBoxYards, otherCarries,
                    otherYards);
        }
    }

    private static final class Tally {

        private final String team;
        private final FormationTally formations = new FormationTally();
        private int redZoneTargets;
        private int redZoneCarries;
        private int endZoneTargets;
        private int firstReadTargets;
        private int airYards;

        Tally(String team) {
            this.team = team;
        }

        void add(PlayByPlay.Opportunity play, boolean firstRead) {
            boolean target = play.kind() == PlayByPlay.Kind.TARGET;
            if (play.redZone() && target) {
                redZoneTargets++;
            } else if (play.redZone()) {
                redZoneCarries++;
            }
            if (play.endZoneTarget()) {
                endZoneTargets++;
            }
            if (target && firstRead) {
                firstReadTargets++;
            }
            if (target && play.airYards() != null) {
                airYards += play.airYards();
            }
        }

        Opportunities opportunities(boolean charted) {
            return new Opportunities(redZoneTargets, redZoneCarries, endZoneTargets,
                    charted ? firstReadTargets : null, airYards);
        }
    }

    private static final class Pending {

        private final String gsisId;
        private final int week;
        private final String team;
        private String player;
        private String position;
        private Snaps snaps;
        private Volume volume;
        private Receiving receiving;
        private Opportunities opportunities;
        private Formations formations;
        private Expected expected;
        private Passing passing;
        private BigPlays bigPlays;
        private Situations situations;
        private Passes targeted;
        private Passes thrown;

        Pending(String gsisId, int week, String team) {
            this.gsisId = gsisId;
            this.week = week;
            this.team = team;
        }

        Game toGame() {
            return new Game(gsisId, player, position, team, week, snaps, volume, receiving,
                    opportunities, formations, expected, passing, bigPlays, situations, targeted,
                    thrown);
        }
    }
}
