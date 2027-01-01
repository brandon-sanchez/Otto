# ADR-0003: Player analysis and the nflverse pipeline

Status: accepted (2026-08-08, issue #14)

Amended (2026-08-15): the weekly stats feed resolves its season from
the NFL season type as well as the week, so the preseason reads last
season's final file. Everything else stands.

Amended (2026-10-04, issue #112): a release timestamp decides whether
to download, no longer what changed. Each stored feed now records which
games, team-weeks or team charts it holds and when each last changed,
and the schedule is stored as a feed to say what a week should hold.
The schedule also decides when the weekly stats and snap feeds move
from last season's final file to this season's, where the 2026-08-15
amendment read Sleeper's week and season type.

Amended (2026-11-13, issue #120): three feeds join the registry, the
play-by-play, ffopportunity's expected points and the player register,
and the stats, snap and FTN feeds keep more of each row. The section
"Free usage evidence, and what unknown means" records the decisions.

Amended (2026-12-22, issue #343): one component, `PlayerAnalytics`,
gathers every fact about a player for a week, so recommendations stop
reasoning over different slices of the data. Each kind of fact comes from
a provider, and a gap is stated with its reason. A comparison's call is
written by code, and the model writes only the reason, held by the
Advice Check.

The spec pins the nflverse sources, their refresh cadence, the
defense-versus-position table and the two player tools. It leaves the
semantics of each open. This ADR records what implementation decided.

## Rank 1 is the toughest defense, and the words say so

A points-allowed rank has no natural direction: half the fantasy world
ranks the softest defense first and the other half the toughest. The
table fixes it at rank 1 allows the fewest points - the toughest
matchup - so a high rank reads as a soft one.

A bare rank still carries no direction to a reader, so the reason
string spells it out: "DET allow 32.5 points per game to RB - 4th
toughest of 4 (2026 season to date through week 1)". The count of
defenses rides in the sentence because a rank means nothing without
the size of the field, and early in a season the table can hold fewer
than 32.

Every matchup rank Otto states follows the same football-analyst
convention. Among defenses, on any stat, 1st is the toughest matchup
and the last the easiest: 1st in points allowed allows the fewest, 1st
in blitz rate blitzes the most. For a remaining schedule, 1st is
the hardest. A player's own stat, such as target share, ranks the most
first. Each ranked fact also carries a colour from the fantasy player's
side: red for a hard matchup or a stat that hurts him, green for an
easy matchup or one that helps, neutral for the middle third.

## The table ranks QB as well as RB, WR and TE

The spec names RB, WR and TE plus a run-defense rank. This league is
Superflex, so two of nine starting slots take a quarterback and "who
has the better matchup" is a quarterback question as often as a running
back one. Ranking all four positions the Player Directory keeps costs
nothing extra and closes a gap the spec's ESPN-style shorthand left.

Run defense stays as the spec has it - rushing yards allowed per game,
ranked the same way round.

## The weekly stats feed tracks one season at a time

Week 1 has no played week of its own, so the spec says it uses last
season's final ranks. Rather than hold two seasons and choose at build
time, the hourly update resolves the season it needs and downloads
that one file: the prior season's final file until a game of this
season is final, the current season from then on. The stored document
records which season it holds and whether it is a prior-season final,
so the nightly build labels the table without asking Sleeper anything.

Whether a game is final comes from the stored schedule, which the
hourly run refreshes before the weekly feeds. Sleeper's week counter
cannot say it: it counts preseason weeks from 1, so the middle of
August reads as week 2 or later while no game that counts has been
played, and it took a live preseason to show that. Only when no
schedule has been stored at all does the counter stand in, as the week
and the season type together: the current season from week 2 on, once
Sleeper says the season is underway, and the prior season's final file
at every other time.

The changeover is self-correcting: once the schedule carries the first
result the asset name changes, so the stored timestamp no longer
matches and the current season downloads on that hourly check.

The rollover the other way needs help, because it changes nothing on
the wire. In week 1 of the next season the same finished file answers
again, at the same publish timestamp it has carried since the season
ended - so the timestamp check says "unchanged" and would leave the
stored copy labelled as a season to date. The unchanged branch
therefore rewrites the prior-season flag from the current week rather
than only moving the checked-at time. Rows follow the file; the label
follows the calendar.

## Timestamp checks for the releases, an ETag for the mapping

nflverse publishes as GitHub release assets, and the release index
carries an updated-at timestamp per asset. That timestamp is the whole
hourly check: the season files run to tens of megabytes and are
republished at most once a day, so an unchanged timestamp costs one
small JSON read instead of a download.

The DynastyProcess mapping has no release index - it is a plain file in
a repository - so "download only on change" is a conditional GET on its
ETag there. Both express the same rule with the mechanism each source
actually offers.

The timestamp says only that a file was republished. nflverse
republishes a whole season file at once, often daily, and corrects
stats through Wednesday, so a moved timestamp cannot say whether week
2's numbers changed or week 4 was appended. Each stored feed therefore
carries its coverage in the same document as its rows: one record per
unit (a game, a team's week, or for the undated depth charts a team's
current chart) with a fingerprint of the rows Otto keeps for it. A
download compares fingerprints with the stored copy, and only a unit
whose kept content moved counts as corrected. A reordered file, a
column Otto drops, or FTN re-pulling old games under a new
`date_pulled` does not. A depth chart is a snapshot dated by its own
`dt`: a chart with a newer date is new data and starts its record
afresh, and only the same date republished with other ranks is a
correction. A unit that drops out of a republished file keeps its
record as a tombstone, so one that returns is measured against what
Otto saw before. A copy stored before coverage existed, or under an
older content version, is downloaded once more to gain it.

Whether a week has arrived is measured against the schedule
(`schedules/games.csv`), which is itself a stored feed: a week is
complete in a feed when every game or team the schedule expects is
held, and anything the schedule cannot vouch for reads as unknown
rather than incomplete. That includes a week still being played for a
feed that waits on results, a week that has not yet started for a feed
published before kickoff, and a depth-chart week whose charts have
since been replaced by newer ones.

## Betting lines come from the schedule

The schedule file carries a spread and a point total for each game.
`spread_line` is positive when the home team is favored. The nflverse
data dictionary says so, and the moneylines agree in 5,287 of the 5,317
regular-season games that have both. A team's implied total is half the
game total, plus half the points it is favored by.

A line counts as evidence only until kickoff. After that it is history,
and the fact is unknown with that reason. A line that moves is not a
schedule correction, so it is left out of the feed's fingerprint. The
line columns are optional, because the schedule must still load if
nflverse drops them.

## One rule decides whether a role is growing

`ShareTrend` judges every share Otto calls rising or falling, so the
chat's trend lines and the start/sit evidence can't disagree. It
compares a player's latest games, up to three and never more than half
of them, with the ones before. A share rose or fell when it moved at
least 8 points and a two-proportion z-score is at least 2. A smaller
move is steady. A move of 8 points that luck could explain is "too
early to call".

The z-score needs independent chances. A team's targets are close to
that, but its snaps are not: a player stays on or off the field for
whole drives. On the 2024 and 2025 seasons with each player's weeks
shuffled, so that no trend was left to find, counting every snap called
a change for 39.5% of players. Counting a game as eight chances called
one for 3% to 6%, against 5% to 8% for target share. Snap share
therefore uses eight chances a game.

Fantasy points get the weekly lines and no direction. Routes run have no
free source during the season, so Otto offers snap share instead.

## nflverse rows arrive in Sleeper's stat vocabulary

Stat columns are translated to Sleeper's stat keys (`rushing_yards` to
`rush_yd` and so on) as the download streams past. Everything
downstream then prices through one `LeagueScoring`, so a projected week
and a played week are counted the same way, and nflverse's own
`fantasy_points_ppr` column is as unusable as Sleeper's `pts_ppr` -
no scoring setting names either.

Team codes are normalized the same way and for the same reason:
nflverse writes the Rams "LA" where Sleeper writes "LAR", and a join on
team that missed a franchise would fail silently.

## A comparison is two estimates, so it rides at Medium

ADR-0001 fixed that a point edge is always Medium confidence: a
comparison of two estimates is doubt by nature, whatever its size.
`compare_players` is exactly that comparison, so it inherits the rule,
and a gap inside the edge threshold is voiced as a coin flip with a
lean.

A player who cannot play - ruled out, or on bye - is not an estimate.
When one of the two cannot play and the other can, the call is a
certainty and rides at High. This is the same line ADR-0001 drew
between a ruled-out starter and a projection difference.

## A comparison reaches the whole Player Directory

The lineup tools resolve a named player against the user's own roster,
because they can only ever move a player he has. A comparison and a
news question reach anyone - the waiver target, the trade candidate,
the player another manager just dropped - so they resolve against the
Player Directory instead. One matching rule serves both (`NameMatch`);
only the candidate set differs.

Ambiguity is never resolved by guessing. The published feeds carry two
players called Justin Jefferson, which is also why every join to
nflverse goes through the id mapping and never through a name.

## A Mute never blinds an Ask

A Mute silences one player's news as a notification class. It does not
touch `get_player_news`: the user asking a direct question is the
opposite of an unwanted interruption, and answering "you muted him"
would be the assistant refusing to answer its own user. This follows
the spec's own line - Mutes silence notifications, they never cancel a
Recommendation.

## The cadence rule ADR-0002 deferred is now implemented

ADR-0002 recorded that "a tool fetches live only when its data is older
than its cadence interval" was not implemented, and that it needed a
per-source fetch clock the Check must not share. That gap is closed
here.

The ETag cache now remembers when each body arrived, and
`SleeperAdapter.cachedWithin(maxAge)` hands back the same wire with a
gate in front: a stored copy younger than the cadence interval answers
without a request. The Check keeps its unguarded reader, because
polling at the Freshness Ceiling is what a Check is. The Ask lane uses
the gated one, so an ordinary question now costs no Sleeper requests at
all rather than a handful of 304s. A 304 refreshes the stored copy's
arrival time, since the answer confirms it is current now.

`get_player_news` is the deliberate exception and is never cached: the
user asks for news precisely when something has just happened, and a
minute-old answer would be the wrong one.

## The nightly build writes nothing rather than an empty table

When the weekly stats have never landed, the build self-reports and
leaves the stored table alone. An empty table would read as "every
defense is equal", which is a claim the data does not support; a
missing one lets `compare_players` say plainly that it cannot see
matchup context, which is the honest answer.

## Team tendencies come from plays, not from a second store

`LeaguePlays` joins the stored play-by-play to FTN's charting on game
and play id when a question or a piece of advice needs it, and
`TeamPlays` works out the rates. Nothing derived is stored, so a
corrected play changes every figure at once. A game FTN has not charted
is left out of the rate and named, never counted as a zero.

How a team calls plays is shown beside the league average, with no rank
or colored dot, because more motion is neither good nor bad for a
fantasy player. What a defense does is ranked, 1st being the toughest.
"Last 4 weeks" means the last four weeks the play-by-play holds, the
same four for every team.

## Line play is measured from plays, not from Pro Football Reference

Each team's offensive line and defensive front get a sack rate, a
quarterback hit rate, how often the quarterback was hit or sacked, the
share of runs stuffed at or behind the line, and adjusted line yards.
Adjusted line yards count a lost yard 1.2 times, the first 4 yards in
full, the next 6 half and the rest nothing, split into left, middle and
right. They are not adjusted for the opponent.

The offense's sack rate leaves out sacks FTN blames on the quarterback,
because they say nothing about his line. A defense keeps every sack it
made. A dropback includes scrambles.

"Hit or sacked" stands in for pressure. On the 2025 season it ranks
teams much as Pro Football Reference's pressure rate does (a correlation
of 0.86 for defenses and 0.79 for offenses), but it counts no hurries,
so it averages 15% of dropbacks against 23%. Otto therefore never calls
it a pressure rate.

Otto reads no Pro Football Reference stats at all (#392). That site's
[data-use terms](https://www.sports-reference.com/data_use.html) rule out
using its content to prompt AI models, and any stat Otto stores can end up
in a prompt. Its pressure rate gives way to "hit or sacked", and yards
before contact to adjusted line yards. Yards after contact and broken
tackles have no free stand-in, so Otto says it doesn't have them. Otto
keeps the site's player ids, which only match one source's players to
another's.

nflverse's `pfr_advstats`, `draft_picks` and `combine` releases all come
from that site. `FeedRegistryTest` fails if a feed reads one of them.

## Free usage evidence, and what unknown means

`PlayerUsage` joins every free usage source into one record per player
per regular-season game, keyed by gsis id:

- **Weekly stats** keep `air_yards_share`, `wopr`, `racr` and
  `receiving_epa`, and each line stores its team's targets and carries
  for that game. Carry share is the player's carries over the team's,
  counted across every position the file lists.
- **Snap counts** keep each player's team and raw offensive snaps beside
  `offense_pct`, so a team's backs can be set side by side.
- **Play-by-play** (`pbp/play_by_play_YYYY.csv`) keeps every target and
  carry. Two-point tries, kneels, spikes and plays a penalty erased are
  not opportunities. A red-zone play starts at or inside the opponent's
  20. An end-zone target is thrown at least as far as the goal line,
  so `air_yards` is at least `yardline_100`. Each target and carry also
  keeps its down, the seconds left in the half and the yards gained, and
  a carry keeps the side it ran to. Each dropback keeps its EPA, its
  completion percentage over expected and whether the quarterback was
  sacked or hit. A catch keeps the yards gained after it less the yards
  nflverse expected there. Every catch and carry keeps its quarter, its
  team's chance of winning before the snap and whether it scored.
  Turnovers, two-point tries, laterals and return touchdowns are kept
  beside them, so a player's plays add up to his fantasy points: they do
  for 5,375 of the 5,379 stat lines of weeks 1 to 16 of 2026, once kneels
  are added back. A touchdown wiped out by the scoring team's own penalty is
  kept apart from the real ones. nflverse leaves the players off those
  plays, so the scorer's name comes from the description, which isn't
  stored. Passing in a neutral script is summed to one row per
  offense and game while the file is read, because win probability and
  expected pass rate on every play would only be added up again. The 2025
  season is 16.9 MB stored and 19.1 MB in memory.
- **FTN charting** keeps the `read_thrown` code of every play with a
  throw. FTN's data dictionary describes the codes differently from
  the data. The real file puts `1` on the first read, and the code
  follows the real file and a fixture recorded from it. A first-read
  target is a play-by-play target whose game and play id carry code `1`.
  Each play also keeps its formation, motion, play action, run-pass
  option, screen, no huddle, defenders in the box, pass rushers, blitzers
  and whether FTN blames the quarterback for a sack. A box of `0` means
  nobody counted it, so it is read as unknown. Each game also keeps which
  passes FTN judged catchable, dropped or contested. FTN lists a game
  before it charts it, with every pass marked not catchable. A caught pass
  could be caught, so a game where fewer than half of the catches are
  marked catchable is read as not charted. In the games of 2022 to 2026
  the lowest share in a charted game is 90%. Baltimore at Tampa Bay in
  week 7 of 2024 was never charted and has 0%. Drops and catchable passes
  only explain a week that was played. Over receiver and tight end seasons
  from 2023 to 2026, neither one early in a season said anything about how
  a player scored later that his points hadn't already, so no projection or
  ranking reads them. FTN charting covers the
  current season only, under CC BY-SA 4.0, and every fact built from it
  names `ftn_charting` as its source.
- **ffopportunity** (`ffverse/ffopportunity`, release `latest-data`,
  `ep_weekly_YYYY.csv`) gives touchdowns beside expected touchdowns and
  fantasy points beside expected fantasy points. Its points use its own
  full-PPR scoring, so they compare players and never stand in for a
  league's points. The file has no season type, so weeks after 18 are
  dropped as playoffs.
- **The player register** (`players/players.csv`) gives birth dates,
  draft capital and the PFR id that joins the snap counts. Only skill
  players from this season or the last are kept. A player the file
  names no complete pick for has no draft capital: undrafted and
  unrecorded look the same in the file, so neither is claimed.
- **The transaction list** (`transactions/transactions_YYYY.csv`) gives
  each NFL roster move with a date and no time. Only trades,
  signings and injured-reserve placements are kept. `trades/trades.csv` is not used
  for trades because nflverse stopped updating it in April 2026. A
  player's status on Sleeper stays the source of urgent injury alerts.
- **The injury reports** (`injuries/injuries_YYYY.csv`) give each listed
  player's injury, how much he practiced on the last day his team
  reported, and his game status, by week. Only quarterbacks, running
  backs, receivers and tight ends are kept. The file grows about once a
  day, so Sleeper and the team's own site stay the source of today's
  status.
- **The contracts** (`contracts/historical_contracts.parquet`) give the
  deal each player is on, from OverTheCap. The year a deal was signed plus
  its length is the wrong end for an extension, which starts when the old
  deal runs out. So Otto takes the last season the deal pays him for, and
  ignores the void years after it. nflverse's CSV of this file leaves out
  the season-by-season pay, so this is the one file read as Parquet.

The register, the transaction list and the contracts have no weeks, and a
team with nobody hurt has no row in the injury reports. Each of the four is one
coverage unit, and readiness answers unknown for them in any week.

Each part of a game record is null when its source does not hold the
player's team in that week. It is zero only when the source holds the
week and lists nothing for him. A back on the field for 35 snaps with no
touches has zero targets, but a week the snap file has not reached
has unknown snaps. A blank optional column, such as `racr` for a player
with no air yards, is null and never zero. A source stored for a
different season than the weekly stats is left out of the join.

## Efficiency and roles from the play-by-play

Each figure covers the season and the last four weeks the play-by-play
holds. Start and sit advice reads both. The last four weeks are left out
until a fifth week is played, because until then they are the season.

- **Quarterback efficiency.** EPA per dropback averages nflverse's
  `qb_epa` over pass attempts, sacks and scrambles. Completion percentage
  over expected averages `cpoe` over the throws nflverse rates, which
  leaves out throwaways. A quarterback is ranked once he averages 14
  dropbacks, or 14 rated throws, a week, the NFL's own mark for passing
  rates. Below that his figures are given without a rank. A pass
  catcher's evidence gives the same EPA for the quarterback with the most
  dropbacks in his team's latest game.
- **Big plays.** Average depth of target is the mean air yards of a
  player's targets, caught or not. He is ranked once he averages two
  targets a week, so a single deep shot cannot lead the list. An
  explosive play is a catch of 20 or more yards or a run of 10 or more.
  Runs of 20 or more are also counted on their own.
- **Situational roles.** A player's share of his team's targets on third
  down and in the two-minute drill, and his part of its targets and
  carries inside the 10 and inside the 5, over the games he played. The
  two-minute drill is the last 120 seconds of either half or of overtime.
  Goal-line work is a snap at or inside the 5. A third-down or two-minute
  share is ranked once he averages one such target every two weeks. The
  inside-10 and inside-5 stats rank by count, because so few of them
  happen that a share would put a player with one of one on top.
- **Pass rate over expected.** A team's passes, sacks and scrambles less
  the sum of nflverse's `xpass`, over its plays in a neutral game script.
  A play is neutral when the offense's win probability is from 20% to 80%
  and more than two minutes are left in the half. Every down counts,
  because `xpass` already allows for down and distance. Rank 1 is the most
  pass-heavy team, which is good news for every position but running back.
