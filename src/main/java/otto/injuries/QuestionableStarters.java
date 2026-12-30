package otto.injuries;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import otto.check.WeekFacts;
import otto.directory.DirectoryPlayer;
import otto.directory.PlayerDirectory;
import otto.directory.PlayerDirectoryStore;
import otto.directory.PlayerHealth;
import otto.injuries.InjuryWording.Cover;
import otto.injuries.InjuryWording.Subject;
import otto.league.LeagueWeek;
import otto.lineup.PlayerPositions;
import otto.settings.SettingsStore;
import otto.snapshot.RosterSnapshot;

/**
 * Says how likely each Questionable starter is to play and who can replace
 * him if he doesn't: someone on the user's bench, or else a free agent.
 */
@Component
public class QuestionableStarters {

    private final Doubts doubts;
    private final PlayerDirectoryStore directory;
    private final SettingsStore settings;

    QuestionableStarters(Doubts doubts, PlayerDirectoryStore directory, SettingsStore settings) {
        this.doubts = doubts;
        this.directory = directory;
        this.settings = settings;
    }

    /**
     * Returns a note for each Questionable player in a lineup for the
     * current week whose game hasn't started, in lineup order. Each reason
     * names its player, so it can stand apart from the headline.
     *
     * <p>Side effects: storage reads for each of them.
     *
     * @param lineup the player in each starting slot, null where it is empty
     */
    public List<InjuryNote> notes(LeagueWeek league, RosterSnapshot roster, List<String> lineup,
            Instant now) {
        return notes(league, roster, lineup, Subject.NAME, now);
    }

    /**
     * Returns the note about one of the user's starters, to be read on its
     * own; empty when he doesn't start, isn't Questionable or has kicked off.
     *
     * <p>Side effects: storage reads for each Questionable starter.
     */
    Optional<InjuryNote> about(String playerId, LeagueWeek league, RosterSnapshot roster,
            Instant now) {
        return notes(league, roster, roster.starters(), Subject.PRONOUN, now).stream()
                .filter(note -> note.playerId().equals(playerId))
                .findFirst();
    }

    private List<InjuryNote> notes(LeagueWeek league, RosterSnapshot roster, List<String> lineup,
            Subject subject, Instant now) {
        if (league.week().weekNumber().isEmpty()) {
            return List.of();
        }
        Backups backups = new Backups(roster, league.week(), lineup, now);
        return lineup.stream()
                .filter(Objects::nonNull)
                .filter(playerId -> roster.playerHealth().get(playerId)
                        == PlayerHealth.QUESTIONABLE)
                .filter(playerId -> PlayerPositions.SKILL.contains(
                        league.week().positionOf(roster, playerId).orElse("")))
                .filter(playerId -> !league.week().games().map(games -> games.locked(
                        roster.playerTeams().get(playerId), now)).orElse(false))
                .map(playerId -> note(playerId, league, roster, backups, subject))
                .toList();
    }

    /**
     * Returns what to know about a player Otto picks to start over another
     * one, as Telegram HTML; empty when he isn't Questionable.
     *
     * <p>Side effects: storage reads when he is.
     */
    public Optional<String> pickedOver(String pickId, String otherId, WeekFacts week) {
        Map<String, DirectoryPlayer> players = directory.read().map(PlayerDirectory::players)
                .orElse(Map.of());
        DirectoryPlayer pick = players.get(pickId);
        DirectoryPlayer other = players.get(otherId);
        if (pick == null || other == null || week.weekNumber().isEmpty()
                || pick.health() != PlayerHealth.QUESTIONABLE
                || !PlayerPositions.SKILL.contains(pick.position())) {
            return Optional.empty();
        }
        Optional<Instant> his = week.games().flatMap(games -> games.lockFor(pick.team()));
        Optional<Instant> others = week.games().flatMap(games -> games.lockFor(other.team()));
        boolean canWait = his.isEmpty() || others.isEmpty()
                || Backups.canWaitFor(his.get(), others.get());
        return Optional.of(InjuryWording.pickedOver(doubts.about(pickId, pick.fullName(),
                pick.team(), week.weekNumber().getAsInt()), other.fullName(), canWait));
    }

    private InjuryNote note(String playerId, LeagueWeek league, RosterSnapshot roster,
            Backups backups, Subject subject) {
        String team = roster.playerTeams().get(playerId);
        Doubt doubt = doubts.about(playerId, roster.playerNames().getOrDefault(playerId, playerId),
                team, league.week().weekNumber().orElseThrow());
        Optional<Instant> kickoff = league.week().games().flatMap(games -> games.lockFor(team));
        if (doubt.almostCertain()) {
            return InjuryWording.start(doubt, kickoff.map(time ->
                    new Cover(time, Optional.empty(), false, true)), subject);
        }
        Optional<Backup> backup = backups.onBench(playerId)
                .or(() -> backups.freeAgent(playerId, directory.read()
                        .map(PlayerDirectory::players).orElse(Map.of()).values(),
                        rostered(league), settings.edgeThreshold()));
        boolean full = league.league().activeRosterSpots() <= roster.activePlayerCount();
        return InjuryWording.start(doubt, kickoff.map(time -> new Cover(time, backup, full,
                backups.benchStillOpen())), subject);
    }

    private static Set<String> rostered(LeagueWeek league) {
        Set<String> rostered = new HashSet<>();
        league.rosters().forEach(team -> rostered.addAll(team.players()));
        return rostered;
    }
}
