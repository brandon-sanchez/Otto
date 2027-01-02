# ADR-0006: Waivers and FAAB

Status: accepted (2026-08-08, issue #17)

Amended (2026-08-09, issue #33): the Role Tag rules are rewritten. A
breakout is now read from the player's own share of his offence, and
the designation route is split into an absence that ends the season and
one the player comes back from. The sections below marked as revised
replace what #17 decided; everything else stands.

Amended (2026-10-03, issue #111): the board is timed to the league's own
claim deadline, read from its Sleeper settings, instead of a fixed
Tuesday. The two sections marked (revised, #111) replace the Tuesday
rules.

Amended (2026-11-13, issue #120): running backs are read by target
share as well as snap share. The section marked (revised, #120) adds
the back's target-share lane; the snap-share lanes stand.

Amended (2026-11-14, issue #122): an evidence-based board is built
beside the scored one, recorded and not sent. The section "The
evidence model" at the end describes it. Until it is sent, every other
section still describes the board the user receives.

Amended (2026-11-14, issue #123): the evidence-based board bids with a
range and a target the model chooses inside bounds code verifies. The
section "The stream cap holds, and the slot bump lands on top of it" is
superseded for that board, and the score-to-share FAAB bands it orders
are never its fallback. The section "Bids are the model's, inside
bounds code verifies" at the end describes what replaces them. The
scored board keeps its bands while it is the one sent.

Amended (2026-11-14, issue #128): the evidence-based board is the one
sent. The scored board runs silently as a baseline and stays one setting
away as the rollback. Every section before "The evidence model" now
describes that rollback board. The section "The evidence-based board is
the one sent" at the end says how the switch, the buttons and a
withheld round work.

Amended (2026-12-22, issue #356): snap counts are read from nflverse's
`snap_counts_new_YYYY.csv` instead of `snap_counts_YYYY.csv`. The
section "Snap counts come from nflverse's new file" at the end says why.

Amended (2027-01-02): a board that fails its checks is written again an
hour later, up to three tries in all, and no new try starts in the last
three hours before claims. The note that no board is coming goes out
only when no try is left.

The spec pins the waiver weights, the three role tags, the FAAB bands
and the Tuesday cadence. It leaves the arithmetic behind several of
them open. This ADR records what implementation decided.

## The 50 projection points scale to one free agent, not to one position

The spec scales the projection component "so the best available free
agent's value earns 50". Points above replacement already answer
"compared to what" inside a position, so the scale that follows is a
single one across all four: the best free agent on the whole board
takes 50 and everybody else takes a share of him.

Scaling per position would say a thin position's best free agent is
worth the same as a strong one's, which is the one thing points above
replacement exist to prevent.

The scale is also computed over every position whatever the question
narrowed to, and so are the replacement levels and the roster-need
read. A player's score must not move because the user asked about his
position alone: one board, whatever asks for it.

## Replacement level has one definition, and this is not it

The ranks that set replacement level - QB 24, RB 24, WR 24, TE 12 -
are `otto.lineup.PositionCutoffs`, configured once as
`otto.replacement-cutoffs` and read by the league-analysis tools as
well as by the board. The waiver score does not restate them. A second
copy would drift from the first the day either moved.

They are deliberately not the Notable Player cutoffs, which the chat
can change and which sit at QB 12. The two lines answer different
questions: a Notable Player is one whose drop is league news, and
replacement level is what a startable player is worth. Superflex
starts two quarterbacks, so about 24 of them are startable even though
only the top 12 are news. Reading the chat-settable line here would
quietly halve the quarterback replacement rank.

That leaves the replacement ranks configurable but not chat-settable,
which is where #15 put them. If the user ever needs to move them by
chat, they follow the Notable cutoffs into the Settings document; the
board reads whatever `PositionCutoffs` it is handed either way.

## A table thinner than the cutoff sets replacement from its lowest rank

Replacement level is the projection of that cutoff rank. Early in a
week, or in any fixture, fewer
players than that carry a projection. Replacement then reads off the
lowest projected player at the position, and the board says so in
words: "only 8 RBs are projected this week, fewer than the RB24
cutoff, so the lowest sets it".

Degrading is right here and abstaining is not, because a replacement
level of zero would price every scrub as a starter and nothing on the
board could be scored at all.

## A breakout is a share of the offence, not a rank (revised, #33)

#17 read the usage breakout as "two consecutive weeks of top-24
positional usage", and had to add a rule that a week with fewer than 24
stat lines at a position abstains, because a top-24 claim over eight
running backs is not a top-24 claim. That workaround is a symptom. A
rank is a comparison against everybody else's week, so it moves when a
blowout or a pass-heavy script reshuffles the busiest two dozen players
without any role changing.

A share does not move that way. It compares a player against his own
team in the same game, so it is self-normalising, it can be read
against a fixed bar, and the thin-table abstention rule is deleted
rather than kept: there is no table to be thin. The board can now read
a breakout off one played week in a fixture of sixteen rows, which is
what week 1 of a real season looks like too.

The rank also read the wrong thing. Two real cases show it. Kyren
Williams began 2023 as the number 2 back with nobody injured anywhere,
took the job on merit in week 1 and is the best waiver pickup in
fantasy history; the injury route cannot see him at all. Puka Nacua
caught 10 of 15 targets in week 1 of the same season, about 39% of his
team's targets, and the two-week route would have missed the only
waiver run that mattered. Both men kept the role. What they have in
common is that they earned it, and what predicts that is their own
share of the offence.

## The two lanes, and the numbers on them (revised, #40)

Either lane is enough, and both are named constants in
`otto.waivers.BreakoutLanes`.

The **fast lane** asks one game at the elite bar, because that is where
the league winners are and waiting a second week means bidding against
everybody else who waited.

- `FAST_TARGET_SHARE` = 25% for WR and TE. A season target share above
  25% is the published line for an elite receiver - fewer than eight
  men in the league sustain 30% with the air-yards lead - so one game
  at that rate is the offence treating him as its first read.
- `FAST_SNAP_SHARE` = 70% for RB. This is the published workhorse line:
  the coach trusted him with seven of every ten offensive snaps.

The **slow lane** asks two consecutive games at the bar of a real role,
which is the role that grows rather than arrives.

- `SLOW_TARGET_SHARE` = 18% for WR and TE. A season target share above
  20% is associated with WR1 finishes; 18% held over two straight games
  is the week-to-week reading of the same line.
- `SLOW_SNAP_SHARE` = 55% for RB. Holding more than half the offensive
  snaps in two straight games identifies the lead side of a committee.

`TREND_GAMES` = 3. A share that rose every week across three straight
games goes in the reason string whatever the tag, because a role
growing in front of the user is worth showing him before it crosses a
bar.

Four rules keep the lanes honest. A player's newest game has to be the
newest week the feed holds, or the claim is about a role he had a month
ago. The games have to be in straight weeks, so a bye or an absence
does not get read as consecutive. No lane fires for a player whose own
designation rules him out this week: that is the week his role ended,
whatever last week's share was.

The fourth rule is about which season the feed holds. Before any week
of this season is played, the stats feed is deliberately last season's
final record, because a defence table has to say something in week 1
and last season is the honest thing for it to say. A breakout is the
opposite case: "he took 91% of the backfield" is a claim about a role
now, and last December is not now. So the lanes read nothing at all
while the feed is the prior season's, and the board says that no week
of this season has been played - which is a different note from the one
a missing feed earns, because they are different facts. The staleness
rule above cannot cover this on its own -
the newest week of last season's file is week 18 of last season, which
looks current to any rule that only compares weeks.

A quarterback has no lane. Nothing a quarterback does divides into a
share of his own offence, and no waiver tag rests on one.

## Where each share really comes from (revised, #40)

The column names were read off the published files before any threshold
was pinned, because a threshold against a column that does not exist is
worse than no threshold at all.

| Input | Release | Asset | Column |
|---|---|---|---|
| Target share | `stats_player` | `stats_player_week_YYYY.csv` | `target_share` |
| Snap share | `snap_counts` | `snap_counts_new_YYYY.csv` | `offense_pct` |
| Roster standing | `weekly_rosters` | `roster_weekly_YYYY.csv` | `status_description_abbr` |

Target share is nflverse's own per-game column and needs no arithmetic
here: it is already his targets over his team's targets in that game,
which is the real team denominator the tag asks for. It is no league's
scoring key, so it rides beside the translated stats rather than inside
them, and a blank or an "NA" reads as absent rather than as zero - a
zero would say the offence never looked at him, which is a claim the
file did not make.

Snap share is nflverse's published offensive percentage and needs no
local denominator. It joins through the Player-ID Map's PFR id.

Both new reads join the fail-soft list that "Only the projections are
load-bearing" sets out, and each one has its own note rather than a
shared one. No weekly stats feed means no share can be read at all. No
week of this season played means the shares on disk are last season's,
which is a different fact and a different sentence. No roster standings
means nothing is season-ending. None of the three stops a board being
priced.

The snap-count release follows the same hourly timestamp check and
download-only-on-change rule as the other seasonal feeds.

## An absence with a return date is a loan, not a breakout (revised, #33)

#17 made any multi-week designation - IR or PUP - a breakout on its
own. Modern IR carries a four-game return designation, so "on IR" no
longer means "gone", and paying a breakout price for a four-game loan
is how a budget disappears. The question that matters is whether the
man ahead has a date he comes back on.

Sleeper cannot answer it. Its players file publishes a single "Injured
Reserve" status with no return designation, so the split is read from
nflverse `weekly_rosters` instead, whose `status_description_abbr` is
the league's own roster-standing code. Only two codes are named as
season-ending: `R01`, reserve/injured with no return designation, and
`R02`, reserve/retired.

The codes are published without a key, so each one was read off the
feed itself. Over the 2024 season, a player is active again in a later
week:

| Code | Meaning | Active again later |
|---|---|---|
| `R01` | Reserve/injured, no return designation | 18% |
| `R02` | Reserve/retired | 4% |
| `R04` | Reserve/PUP | 59% |
| `R48` | Reserve/injured, designated for return | 75% |

### PUP and the non-football lists are not season-ending here

#33 named PUP and the non-football lists as season-ending. This ADR
does not follow that list, and the deviation was put to the user with
the rates above and approved by him explicitly.

The deviation follows #33's own principle rather than departing from
it. The ticket says the distinction that matters is "does he revert
when the starter comes back". Applied to the feed instead of to a
guess, that principle puts `R04` with `R48` and not with `R01`: a man
on PUP is back inside the season more often than not. Naming PUP
season-ending would keep the ticket's words and break its rule.

What settled it is that the two errors do not cost the same, and the
asymmetry is severe.

- Calling PUP season-ending when it is not tags a breakout on a
  four-week rental. That is a $50 bid on a man who gives the job back,
  and the money is gone.
- Calling PUP returning when it really was season-ending costs a $5 bid
  on a genuine breakout. The fast usage lane then catches him the
  following week, at 25% or 65% of his own offence.

One error has a safety net inside this same feature. The other has
none. The set is built around that.

Rarer codes are deliberately left unnamed. The file carries a long tail
of reserve codes that appear a few dozen times a season, too few to
measure and published with no key to read them by, and naming one on a
guess is how a wrong bid gets made. The error the two directions cost
is not the same. A season-ending code this set does not know costs a
breakout the board should have tagged, which the usage lanes may catch
anyway. A returning code wrongly named season-ending costs real money
on a man who is back in four weeks. The set errs the cheap way, and it
grows only when the feed itself gives a number to grow it on.

The standing therefore has three states, not two, and the board says
which one it is. A named code means the season is over. Any other code
means he comes back. No row at all - a feed that never downloaded, or a
player it has never seen - means the board does not know, and it says
so on the man's own line rather than printing either claim. A read that
collapsed "he comes back" and "I cannot tell" into one answer would put
a fact on the board that no feed supplied, which is the failure this
system treats as worse than silence. Only the first state tags a
breakout, so a board with no standings tags none.

The second state is worded as "not on a list that ends his season"
rather than as "he comes back on a date", because only some of these
codes name a date. A man who is merely Out for Sunday carries the
active code, and promising a reversion date for him would be the same
invented fact in a smaller way.

Two rows can share a player's newest week, because a man claimed or
traded inside a week appears twice. The order the file happens to list
them in is not a fact about him, so a tie is settled by the code and
settled the conservative way: the standing that does not end his season
wins. Only the four positions the Player Directory keeps, and only
regular-season rows, are stored at all - the published file carries the
whole league down to the offensive line, and none of it can be the man
ahead on a chart this system reads.

The 10 usage points are unchanged and still key off the Player
Directory's own health: those points say the man ahead cannot play this
Sunday, which is true either way. Only the tag reads the standing.

## Snap share leads the running-back workhorse read (revised, #40)

The `snap_counts` feed is now checked hourly by release timestamp and
downloaded only when its season asset changes. It publishes
`offense_pct`, so Otto reads the coach's decision directly rather than
reconstructing it. Sleeper players join to those rows only through the
DynastyProcess Player-ID Map's `pfr_id`; a missing map entry or snap row
is unknown, never zero. The directory fixture confirms the candidates
used by the board have PFR mappings before the read is relied on.

For running backs, snap share leads: 70% in one week is the fast
workhorse lane, and 55% in two straight weeks is the slow lead-back
lane. Opportunity share remains useful context in weekly stats, but it
no longer decides the RB breakout tag because touches are an outcome of
being on the field, while snaps measure whether the coach entrusted him
with the role. Every tagged player with a current snap row says how much
of the offence he played in the reason string.

Snap share is deliberately not a guard on the WR fast lane. In the 457
WR/TE games from 2023 that cleared 25% target share, a 60% snap guard
removed only 24 (5%), mostly established players who left early or were
limited. It changes no useful waiver decision, so WR and TE tags still
lead with target share; their snap share is explanation, not a gate.

This supersedes #33's decision not to download snap counts. Live tag
behaviour showed that touches answer usage while the workhorse finding
was specifically about the role the coach put on the field.

## A back's receiving role is read by target share too (revised, #120)

Snap share alone missed backs whose role grows through the passing
game. Keaton Mitchell took 19% of the Chargers' targets in week 4 of
2026 on 37% of the snaps, and no snap lane could see it. A back is now
read on two lanes, snaps and targets, and either one tags him:

- `FAST_BACK_TARGET_SHARE` = 20%. The best season-long target shares
  for backs sit near 22-23%, so a 25% bar almost never fired. A fifth
  of his team's targets in one game is still a real spike.
- `SLOW_BACK_TARGET_SHARE` = 15% in two straight games. A season share
  near 15% belongs to the backs whose receiving work makes them weekly
  PPR starters.

A rising three-game share is reported per lane and says which share
rose. When the target lane tags a back, his newest snap share rides in
the reasons, as it does for a receiver.

## A stream is a matchup that explains more than half the edge

The spec defines a stream as a projection that "comes mostly (over
half) from this week's matchup context, not from the player's role".
The defence-versus-position table makes that arithmetic, and the units
have to line up for it to mean anything.

The table counts what a whole position group scored against a defence,
so the excess a soft defence gives up cannot be handed to one player
as points - a team's third receiver does not inherit the lift its
first one earns. The excess is therefore read as a ratio to the
average and applied to the player's own projection. That leaves the
matchup's share in his units, which is what makes it comparable with
his points above replacement. Over half of that edge explained by the
matchup is a stream.

Without the table nothing can be shown to be a matchup play, so no
candidate is tagged a stream and the board's notes say why. An unknown
matchup is never called a soft one.

## A garbled budget stops the document; it never reads as zero

Sleeper's `waiver_budget` and `waiver_budget_used` are whole numbers
today. A value that arrives as something else - a string, a fraction,
a number too large - now fails the document it came in, the same way a
missing `roster_id` or a drifted `start_time` already does.

Reading it soft was the tempting option and the wrong one. Money is
the one number a silent zero must never stand in for: an unreadable
budget would price every bid at $0 and call it advice, and unreadable
spend would offer the user money he has already spent. Both are
confident wrong answers about his own team.

The cost is real and is accepted here: the budget rides in the league
and rosters documents, so failing on it also costs that Check its
Snapshot. The user hears which feed broke, the previous Snapshot
stands, and the next Check recovers - which is the behaviour the spec
asks for when a source goes bad. The alternative, a per-field result
type for two integers, would be more machinery than the problem
deserves and the only field in the adapter that worked that way.

## Chart dates are parsed, not compared as text

Which depth chart is newest decides which one describes this week, and
the rank a player held on the one before it is what the waiver score
reads as a promotion. Comparing the raw `dt` strings agrees with the
calendar only while the format never moves: a bare date beside a
timestamp, or an offset beside a Z, would reorder the snapshots
silently and hand the promotion to the wrong chart.

So `dt` is parsed to an instant, in any of the three shapes the column
has been seen in - an offset timestamp, a bare local timestamp, a bare
date - and a value none of them read is drift that fails the download.
Sorting it as text instead would keep the feed and lose the meaning.

## Who was ahead on the chart is read from the chart before this one

A depth chart that already shows the promotion has nobody above the
promoted player, so "the player ahead of him went to IR" cannot be
read off the newest chart alone. The stored chart therefore carries
each player's rank on the chart published before it, and "ahead" means
above him now or above him then. Nothing else about the older chart is
kept.

The two rules the spec draws are kept apart. Ten usage points go to a
candidate whose man ahead is Out or worse. The breakout tag asks for
more than that, and what it asks for is above, under "An absence with a
return date is a loan, not a breakout".

## Negative news wins, inside an item and across the feed

The news component has to read words, and the model may not: it owns
language and never a number. So a keyword read of Sleeper's headline,
report and analysis decides it, coarse on purpose and deliberately
pessimistic. A bad word anywhere in an item makes the item negative,
and a negative item anywhere in the window makes the feed negative.

A player who is the new starter and also questionable is not a player
to bid on, and reading it the other way round would pay 15 points for
exactly the pickups that burn a budget.

## News is read for a shortlist that says where it stopped

News is one live request per player and there are hundreds of free
agents, so it is read last and only for the candidates who could still
reach the answer. A candidate whose best possible score - his score
with all 15 news points - sits below the worst possible score of the
last candidate already in the answer cannot enter it however good his
news is, so his feed is never read.

That rule is exact, and where it stops so is the board. It is also
bounded at twenty-five reads, because one question must never storm
the feed. When the bound cuts the set short the board says so in its
notes and each unread candidate carries the reason on his own line, so
a zero the reader would take for a checked feed never appears. Only
the bound is a compromise; the rule above it is not.

Reading the whole field instead would cost hundreds of live requests
per question. If waiver questions ever need more reach than this, the
answer is a cached news pass on the Check loop, not a longer wait on
the chat.

## The stream cap holds, and the slot bump lands on top of it

Superseded (#123) for the evidence-based board by "Bids are the model's,
inside bounds code verifies". It still describes the scored board's
bands.

The FAAB adjustments are ordered, and the order is the argument. A
breakout moves up one band. A stream is then capped at 10% of what is
left. The five-point bump for a pickup that fills a slot the user
cannot legally fill this week is applied last, so it lifts even a
capped stream: the cap says "do not pay up for a matchup", and the
bump says "this one plugs a hole you actually have". A capped stream
that fixes a bye-hit slot bids 10-15%, not 10%.

The spec pins the breakout raise for the top two bands only. The
ladder is applied uniformly - every band moves up one rung, with the
top band's raise pinned at 40-60% as written - so a breakout is priced
the same way whatever it scores.

## The evening before the claim deadline is a calendar date, not an offset (revised, #111)

Each league states its claim day in `waiver_day_of_week`, counted from
Monday: 2 is Wednesday and 1 is Tuesday. Sleeper publishes no league
timezone. Its weekly run starts at 03:00 America/New_York on the claim
day for every league, and claims are due when it starts. Real league
transactions show the run at 03:04-03:12 Eastern on both sides of the
November clock change. `LeagueRules` reads the claim day, and the
deadline is that wall-clock time in that zone.

The Alert instant is 18:00 America/Los_Angeles on the local day before
the deadline. On Sleeper's default schedule that is Tuesday evening.
The zone's rules then decide the offset, so the September board lands
at 01:00Z and the November one at 02:00Z with no offset written down
anywhere. The zone is pinned in the code rather than read from the
clock, because the Check runs in UTC.

Every Check asks one question. Has the evening before the next claim
deadline begun, and does the Event Log already hold that evening's key?
The 1-minute loop plus one key is the whole timer, and no scheduler is
added.

A league whose claim day Sleeper does not state, or one on custom daily
waivers, has no known deadline. It gets no scheduled board rather than
one timed to another league's schedule.

## The board answers to the same two switches as every other Alert

`Trigger.WAIVER` is the board's own trigger, so the Settings document
switches it off like any other and a Mute silences `class:waiver`
alone. Without the trigger check the user could turn the board off by
chat and still get it every Tuesday; without a class of its own the
Mute tap would fall through the cascade in `AlertActions` to the
legality class, and a user who wanted one quiet Tuesday would lose
every illegal-lineup warning instead.

The two switches differ in what they cost. A Mute silences the message
and the board is still computed, which is what a Mute means everywhere
else in this system. A trigger switched off stops the board being
built at all - there is no Recommendation to keep, and building one
would spend live news requests on an answer nobody will read. The
weekly comparison's baselines are the one exception: they are built
whatever the two switches say, so every week gets a comparison.

## A board that missed its evening is never sent late (revised, #111)

A board that arrives after the claim deadline is advice about claims
that have already processed. The board goes out between its evening
and the deadline or not at all. Once the deadline passes, the next
deadline is a week away and its evening has not begun. The Event Log
stays empty for the missed evening, which is the honest record of a
board that never went out.

The cutoff is the deadline itself, a wall-clock time in a named zone,
for the same reason the 18:00 instant is. A duration would have to be
picked against one of the two offsets and would be wrong under the
other. On the default schedule the deadline, 03:00 Eastern, is
midnight at the end of the Tuesday in Los Angeles.

That leaves the whole evening to retry. A Check that could not reach
the projections at 18:00 keeps trying every minute until the deadline,
because a board at 21:00 is still a board the user can plan the claims
from. Tightening this to a few minutes of scheduler jitter would trade
a real outage, no board at all that week, against a risk the deadline
cutoff already removes.

A board that could not be computed records nothing either, and neither
does one with nobody on it: "no targets this week" is not worth a
text. Both leave the next Check inside the window free to try again,
and only a board Telegram accepted is written down.

## Two limits the source and the medium impose, both spoken

Trending is a top-N list, not a per-player counter: Sleeper publishes
the most-added players and nothing else. A player outside the list
scores no trending points, because the source has no count for him to
log-scale. That is the source's limit, not a rule of the score.

How deep the list runs is the Watchlist watcher's choice, not the
board's: both read the same window and the same top twenty-five, so
one poll and one cached body serve both. Asking for a different depth
would double the requests to say the same thing.

"Any count" is honoured up to fifty targets. Past that a chat reply
stops being a message and starts being a spreadsheet, and the news
bound above would leave most of the tail unread anyway. A request for
more is answered up to fifty and the board says in its notes that it
was cut, so the user knows he asked for more than he got.

## Only the projections are load-bearing

Every other input fails soft into a note: no depth charts means no
usage points, no defence table means no stream tags, no trending means
no trending points, and each says so on the board. The projections are
half the score, and a board without them would be a ranking of rumour,
so the tool answers that it cannot price one instead.

## A candidate who beats nobody named is ranked below, not dropped

`replacing` names the players the user would drop, and every candidate
then carries what he projects over each of them. A candidate who
out-projects none of them stays on the board. He is ranked below every
candidate who beats at least one, and his own line says that is why he
sat down.

Dropping him instead was the other option and is the wrong one. "Nobody
out there is better than what you have" is the answer to the question
the user asked, and a board that hides the losers says it with an empty
list - which is what a broken feed, a bad name and a quiet week all look
like. Keeping them shows the user the gap he is looking at, and the
gains on their lines are the evidence.

The rule is the board's, not the reader's, so the board states it in its
notes. A rule the reader has to infer from an ordering is a rule that
gets inferred wrong.

## When nobody beats the drop, the board says so first

Ranking the losers below the winners is not enough on its own. When no
candidate on the board out-projects anybody the user named, the board
leads with that in words: nobody beats him, here is the closest there
was, and here is the gap he fell short by. The ranking follows it,
because the user may still want to see who came nearest.

The user asked for this directly. His words were that if nobody is a
better option than what is on his bench, or than the man he is trying to
replace, then say so flatly and say why. So it is a field of its own at
the head of the board and not a note at the foot of one - the notes are
where the board says what it could not see, and this is not a limit of
the board. It is the answer.

The gap is part of the answer and not decoration. "Nobody is better" and
"nobody is better, and the nearest missed by a tenth of a point" lead to
different decisions next week, and only one of them is worth watching
the wire for. A gap that rounds away is a tie and is said as one: "0.0
short" reads as a number when the honest word is level.

The claim covers only the named players the board could actually price.
A player with no projection was never measured against anybody, so he is
not in the sentence that says nobody beats him - he gets his own clause
saying he went unmeasured. A claim the notes below it disclaim is worse
than no claim. Where no candidate carries a projection either, there is
no closest and no gap to report, and the answer says that rather than
reporting one.

The same sentence answers the same shape of question from `needs_only`.
A user who is short at nothing hears that he is short at nothing and
why, in one voice with the drop side, rather than getting an empty list
and a footnote. Two ways of saying "there is nothing to do here" would
be one way too many.

The partition is a sort key, never a filter, and it is applied to the
final ranking alone. The news shortlist is chosen on the scores by
themselves, exactly as it is for a board with no drop side.

Leading the shortlist with the partition was the tempting option and
would break the invariant above it. Which candidates get a news read is
which candidates can earn news points, so reordering the reads would
move the news component of a score - and the same player would then
show one number on Tuesday's board and another when the user named
somebody to drop, on the same data. A candidate the partition promotes
past the shortlist therefore carries an unread feed, and says so on his
own line, which is what an unread feed has always said here.

That narrows one older claim on this page. "News is read for a shortlist
that says where it stopped" says a candidate who cannot reach the answer
on news never has his feed read, and that stays exact for the score. It
is no longer exact for the board: with a drop side, a candidate the
score alone would have left off can be shown, because the question is no
longer which candidate is best. The shortlist is a rule about scores,
and the partition is a rule about which answer the user asked for.

## A gain needs a projection at both ends

A gain is the difference between two projections, so it is reported
only when both exist. Where either side has no stat line the line says
which projection is missing, the board says so in its notes, and no
number is printed.

Reading a missing projection as zero is the trap this avoids, and the
drop side walks straight into it: the player a user most wants to drop
is the one on bye, and a bye-week zero would price every candidate on
the board as a large upgrade over him. The board already refuses to
read a candidate's own missing projection as zero, for the same reason.

A named player with no projection is not refused, because "I cannot
price him" is a smaller problem than "I will not answer". He simply
takes no part in the partition, and when no named player carries a
projection at all there is nothing measurable on the other side of the
swap, so no candidate is ranked below any other for losing to him.

## Narrowing to a need happens after the board is priced

`needs_only` keeps the board to the positions where the user has no
bench player above replacement level. It reads the same roster-need set
that the 1.1 multiplier reads, so one definition of a need serves the
score and the filter.

It runs last. The replacement levels, the roster-need read and the
50-point scale are all computed over every position before anything is
narrowed, exactly as they are for a question about one position. A
number on this board is the number the Tuesday Alert would have shown,
and the basis still names the best free agent on the whole board even
when he plays a position the filter removed.

With a need nowhere, the board says so in words rather than returning an
empty list. The two states are different answers - "you are covered
everywhere" and "I found nothing" - and only one of them is good news.

## A drop can open a hole, so it can cancel the slot bump

The five-point bump pays for a pickup that fills a starting slot the
user cannot legally fill this week. A drop can never fill such a slot;
it can only open one. So when a named player is a healthy starter,
dropping him empties a slot the user can fill today, the swap moves the
hole instead of plugging it, and no bid on that board carries the bump.
The board says which drop cost it.

A named player whose slot is already broken - he is on bye, or a
designation rules him out - does not cancel anything. That slot is a
hole before the swap and after it, and swapping him for a player who can
start is the case the bump exists for.

The rule is deliberately coarser than a full re-optimisation of the
lineup. Asking whether the swap reduces the count of unfillable slots
would mean solving the assignment twice per candidate, for an answer
that only ever moves a bid by five points. The conservative reading -
any healthy starter dropped cancels the bump - is cheap, and it errs
towards the smaller bid.

## A drop the user does not roster is refused by name

A player named in `replacing` who is not on the user's own roster stops
the board with a refusal that names him. Skipping him quietly was never
an option: a board priced against nobody reads exactly like a board
priced against the man the user meant, and he would act on it.

The two refusals are kept apart. "He is not on your roster" and "I have
never heard of him" are different problems with different fixes, and the
user cannot tell a typo from somebody else's running back if both come
back as the same sentence.

## The evidence model (#122)

The scored board above ranks free agents by a fixed 100-point sum. The
evidence-based board replaces the sum with evidence the model weighs
and code checks. It is built at the same evening as the scored board
and saved as a Decision Record. It is the board the user receives; the
scored board is built only as a baseline.

### Every free agent is screened, and no lane has a weight

Every player at QB, RB, WR and TE with an NFL team and on no roster in
the league is screened. Each kind of evidence is a lane:

- **Role and opportunity**: snaps, targets, carries and their shares,
  air-yards share, red-zone, end-zone and first-read work, and expected
  points, for each of his last three games.
- **Production**: what he scored in each of those games in the league's
  own scoring, and the box score behind it.
- **Trend and efficiency**: whether his share of the work is growing or
  shrinking, his yards per carry and per target, what he scored against
  what his chances were worth, and Otto's estimates of the routes he runs
  and whether he stays on the field in each personnel grouping. The other facts Otto holds about
  him are already in the lanes above, so this lane leaves them out. It
  names nobody.
- **Projections**: this week's projection in league scoring.
- **News**: the original reports the research cache holds about him
  from the past week. The board reads the cache and never the live
  feed.
- **Trending**: Sleeper's adds over the last day. This is attention, so
  it is context for the model and never a cutoff.

Each lane names the free agents its own evidence makes worth a look:
the three best at each position on its own measure, or the most-added
players. The pool is the union of those names. No lane is weighed
against another. A player whose lane value is unknown is never ranked
by that lane, because an unknown is not a low value.

The Decision Record lists every free agent screened, with the lanes
that named him or the fact that none did.

### The model ranks and writes, and the advice check holds it

Each candidate goes to the model with every lane's evidence, the roster
needs and the user's roster. Each piece of evidence carries its source,
publication time, retrieval time and scoring basis. The model chooses
who is worth a claim, ranks them and writes the reasoning, or opens
with a hold when no pickup helps.

The board's text passes every advice check that lineup Alerts pass:
names, numbers, claims against their cited evidence, the voice rules
and the dollar rule. The board adds its own checks. It may recommend
only screened free agents, each once. It may not write a score or a
"Cons:" list, and no opening or entry may run past 700 characters. A
board that fails twice is withheld. The scored board is never put in
its place.

### The message is the accepted compact board

The message is variant A of the waiver message prototype. It holds at
most five ranked entries. A "View all options" line and button point
to the rest, and their reasoning is checked too. A holding board lists
its speculative moves under "If you still want to make a move". The text
splits between entries, so each Telegram message stays under 4,096
characters. Each entry shows the published consensus when there is
one and Otto's bid, as described in the next section.

### One record per claim round

The run id is a hash of the league and the claim deadline. Every Check
from the evening the board is due until the deadline finds that round's
record and stops before reading any evidence. A board Telegram has not
accepted yet is sent from that record, so a retry costs no model call.
The usage lane parses the stored play-by-play and charting, so this
rule also keeps that cost to one parse per round. When there is no player directory or no roster for
the user, nothing is recorded, and the next Check tries again.

### The board waits for the latest week, then falls back

A board built before the latest completed week arrives would present an
older week's numbers as the latest. So the board checks that week
first. The week owed is the newer of two weeks: the schedule's latest
completed week, and the week before Sleeper's current week. When the
schedule's results lag behind Sleeper, the board still owes the week
Sleeper has moved past. That week's games then read as unfinished, and
the board holds. An older complete week never passes for the latest.

The board waits for the weekly stats and the snap counts, because they
carry every candidate's production and role. The play-by-play, the FTN
charting and the expected points add optional metrics, which read as
unknown when absent. Their gaps go into the board's missing data, but
the board never waits for them.

While a required feed lacks the week, each Check records nothing and
tries again on the next minute. From three hours before the league's
claim deadline, the board is built from what has arrived. That
fallback board opens with a note that code writes, not the model. The
note names each missing game or team and says what the advice rests on
instead. The same gaps go to the model as missing data. A free agent
whom only the trending lane names stays in a fallback pool, labelled
"trending, but this week's usage numbers aren't in yet". The lanes
that would back him with football are short a week, so leaving him
out would hide a pickup the user may already be hearing about. The
label goes into his evidence, his Decision Record reason and a line
under his board entry, and the board's note says such pickups are
marked. The model is told never to present that popularity as usage,
role or production.

The fallback is built once, like any other board, so a round whose
first Check falls inside the buffer still gets it before the deadline.
Data that arrives after the fallback does not rebuild the round.

### The boards are compared every week

The scored board keeps running silently beside the evidence-based
board, so the evidence-based board can be judged and rolled back. In the same
window as the board, Otto records the round's baselines as one Decision
Record that is never sent:

- **Scored board**: the scored board's top five.
- **No pickup**: claim nobody.
- **Need first**: the best-projected free agents at the neediest
  position. A position that fills an open slot comes first, then the
  position of the user's lowest-ranked slot against the league.
- **Player rank only**: the best-projected free agents, whatever the
  roster needs.
- **Top trending adds**: Sleeper's five most-added players as published,
  rostered ones included.

The baselines are built even while the waiver trigger is off or
`class:waiver` is muted, and are never sent, so every week gets a
comparison. They include the scored board's top five, so the scored
board is still ranked, and spends its live news requests, in a week
where it is not sent.

Each strategy is judged on net lineup gain: the points the user's best
lineup would have scored that week with the pickup on the roster and
without the player the claim drops, less what it scored without the
pickup. The board's pickups drop the player it named. A baseline's
pickups, on a full roster, drop the active player projected lowest for
the week, an unprojected player first. The lineup is the user's roster
as it stood at decision time, IR and taxi excluded, in league scoring
and from actual points. A pickup who would not have started gains
nothing, one whose drop would have started can lose points, and no
pickup gains nothing by definition. Only players who were addable
(on no roster in the league) and legal (a starting slot takes their
position) at decision time are counted. Each strategy reports how many
pickups it proposed and how many were counted, and the comparison
reports how many of the six decisions it could judge. A board that was
withheld made no decision that can be judged.

A round is judged once the week's stats are complete and nine days have
passed since its claim deadline. By then the Thursday stat corrections
have landed. The comparison is stored once as the baselines' outcome
record, under `outcomes/`, and is never revised. The pass margins
between the strategies are set after the dry run, once the week-to-week
noise is known.

## Bids are the model's, inside bounds code verifies (#123)

The scored board reads a bid off a fixed share of the budget for each
score band. The evidence-based board does not use those bands, even as
a fallback. The model chooses each pick's range and target from the
player's ceiling, how long his value lasts, scarcity, the user's lineup
gain, the cost of the drop and the competition, and says why the top
of the range is where to stop. Code decides only what a legal bid is.

### Code verifies the bounds, and an unknown budget states no dollars

FAAB is read from `waiver_type == 2`. In a FAAB league the budget left
is the league's `waiver_budget` less the user's `waiver_budget_used`,
and the minimum is `waiver_bid_min`. Sleeper takes whole dollars, so
bids move in steps of $1. The user may set the most he will bid on one
player by chat (`max_bid`). Every bid must be whole dollars, with
`minimum <= low <= target <= high`, and `high` no more than the budget
left or the user's limit.

When Sleeper does not say whether the league bids FAAB, or its budget
or minimum cannot be read, bids are withheld: no entry carries a bid,
the message says why under the opening, and the advice check refuses
any dollar amount. A league that claims by priority carries no bids
and says nothing about money. A verified budget of $0 is different
from an unknown one: with a $0 minimum, a $0 bid is legal and is
shown.

### The league's own bidding comes first

The model reads the competition in the league before anything
published: every rival's budget left, and every FAAB claim this
season, week by week, with the lost claims beside the winning one. A
lost claim is the only record of what a rival was willing to pay. The
history lists the 30 most recently settled claimed players.

### A published consensus needs three independent sources

Published suggestions are read from the original reports in the
research cache. Each credited source counts once, by its newest report,
so syndicated copies never add weight. A suggestion is comparable only
when its denominator is known: a share of the budget, or dollars of a
stated budget. A range counts by its midpoint. The average of the
comparable suggestions is shown, converted to the league's budget, only
when at least three exist. One or two are shown as limited evidence.
Dollars whose budget the source does not state are listed and never
converted.

### Claims placed together stay affordable together

A pick can name the rostered player it replaces. When the user's
active roster is full, every pick must name one, and the drop must be
on the active roster, not on IR or the taxi squad. The model lists the
picks meant to land together. They must drop different players, fit
the open spots plus those drops, and stay affordable together at the
top of every range, so one higher bid cannot break the rest of the
plan. The message names them apart from the alternatives, which
compete for the same roster spot.

## The evidence-based board is the one sent (#128)

The property `otto.sent-waiver-board` names the board that reaches the
chat: `EVIDENCE`, the default, or `SCORED`. Both boards are built every
round, so the switch is the rollback: with `SCORED`, the scored board
goes out from the next Check, and the evidence-based board is still
built and recorded as a dry run. No week of records is lost in either
direction. `docs/deploy.md` gives the steps.

The evidence-based board answers to the same two switches as the scored
board. With the waiver trigger off, it is not built at all, so it spends
no model call. While `class:waiver` is muted, it is built and recorded
as a dry run, as it is while `SCORED` is sent, so the muted week can
still be judged against its baselines. Each round is decided once: a
round recorded as a dry run stays one, and unmuting or flipping the
switch before the deadline never sends its board or its withheld
notice. It goes out under the same Alert key as the scored board, so
Done, Ignore and Mute act on it as they did on the scored board, and
the Mute tap silences `class:waiver`.

### A board that cannot be checked is withheld, and the user is told

A board that fails its checks twice is never replaced by the scored
board. The user gets a short note, written by code, that no board is
coming this round and that claims are his to place. When the model
cannot be reached, each Check tries again until three hours before the
claim deadline. From then on the round is withheld and the same note
is sent. A round's note goes out once, like a board.

### The full list is a button

"View all options" is an inline button under the board. A tap sends
every ranked entry, from the list the Decision Record kept when the
board was built. The list is therefore the one the user read, and the
tap costs no model call. A board of five or fewer entries has no
button.

### A long board goes out in parts

A board longer than one Telegram message goes out as several messages,
split between entries, with the buttons under the last. The outbox
records each part Telegram accepts. A retry sends only the parts that
are still missing, so the user never receives a part twice.

### Held advice goes out under the board

Role-slip advice held for the board goes out under "About your roster",
after the entries, word for word as it passed its checks. It is
forgotten once Telegram accepts the board. Its text lives in its own
Decision Records; the board's record keeps the board alone.

## Snap counts come from nflverse's new file (#356)

nflverse builds `snap_counts_YYYY.csv` from Pro Football Reference, whose
terms do not allow its data in AI prompts, and Otto puts snap shares in
its prompts. Since 2026-12-10 the same release also carries
`snap_counts_new_YYYY.csv`. Otto reads only that file.

nflverse has not documented the new file. Its builder labels the source
"gbs", which appears to mean the NFL's official game books, but that is an
inference. The file still lists each player's Pro Football Reference id,
which Otto uses only to match his row to him, through the player register
or the Player-ID Map. On 2026-12-22 the two files agreed on the offensive
snaps of all but 22 of the 47,525 player games they share across 2025 and
2026.

There is no fallback to the old file. nflverse may rename the new one, and
then the download fails, the operator is alerted, and nflverse's snap
share is unknown for the weeks not yet stored. Once part of the season is
stored, the waiver board can still fill a late game from Sleeper's own
snap counts. The rows are stored under a document name of their own, so
rows kept from the old file are never read again.

A paid source was the alternative. It stays a last resort, because the
free file has every column Otto reads.
