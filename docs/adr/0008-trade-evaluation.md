# ADR-0008: Trade evaluation

Status: accepted (2026-08-09, issue #18); amended 2026-11-16 (issue #222) for
league shape, market values and draft picks, and 2026-11-16 (issue #226) for
trade ideas

Amended (2027-01-02): trade ideas are now built with at most four pieces
a side.

The spec pins the valuation formula, the verdict bands and the leverage
note. It leaves the shape of each open: what "rest of season" reads
from, which roster a fit factor is measured against, what a percentage
is a percentage of, and what happens to the parts of a trade that are
not players. This ADR records what implementation decided.

The first acceptance criterion was reopened during implementation. It
priced each player once, against whoever received him, which forced the
two teams' nets to mirror each other and made a trade that is good for
both impossible to describe. The user replaced it with the four-way
model recorded below.

## A closed deadline marks the price instead of hiding it

The league's `settings.trade_deadline` names the week trading closes in.
Sleeper closes trading when the last game of that week ends, usually
Monday night, and a trade accepted before then still completes when its
review period ends later. Sleeper's own week number stays on the deadline
week for a day or two after that game, so the week number can't say
whether trading is open. Otto reads the stored nflverse schedule instead:
trading is closed once every game of the deadline week has a result, or
once the week's last kickoff is 3 hours 30 minutes old. That length is
longer than a typical game on purpose: telling the user trades are closed
while the last game is still being played costs him a legal trade, and
telling him they are open a few minutes too long costs one failed try.
When the schedule can't be read, doesn't list the week, or lists the last
game without a kickoff time, trading counts as closed from 08:00 UTC on
the Tuesday after the week's first game, counted from the season start
date Sleeper publishes.

Otto still prices a trade after trading closes because the user asked
for the information. The first field in the tool result says that the
deadline passed and that the trade can no longer be submitted. The Ask
tool tells the narrator to start with that field. The user gets the
requested price without mistaking an impossible trade for a legal one.

During the deadline week, while its last game has not ended, the field
says when trades close, that a trade has to be proposed and accepted
before then, and that its review period can finish afterward. Before
that week, the result does not include the field. An absent, null, zero,
or negative setting means that the league has no deadline, and so does
99 or any week from 18 on. It never becomes a week-zero deadline.

`settings.disable_trades` turns trades off for the whole season. Otto
treats that league as closed in every week, with a field that says
trades are turned off.

Once trading is closed, Otto returns no Leverage Note. The note would tell
the user what the partner may pay for, although the partner can no longer
trade. The price remains useful without that prompt.

## Rest of season is a sum of weeks, because that is all Sleeper sells

Sleeper publishes projections one week at a time and a schedule one week
at a time. There is no season endpoint, so a season total is the sum of
the weeks from the current one to the last week of the regular season -
the week before `playoff_week_start`.

That shape is not a workaround; it is the only shape that can count a
bye as zero. A bye is a week the player's team has no game in, and only
that week's own schedule says so. A season-level number would have to
assume every player plays every week, which prices a player with two
byes left the same as a player with none.

The cost is one conditional GET per remaining week per feed, through the
cadence-gated adapter ADR-0003 introduced. A second trade question
inside the cadence interval costs nothing at all, and the reads are
shared with every other Ask.

A week whose projections or schedule never arrived is left out of the
total and named in the notes. Counting it as zero would be
indistinguishable from a bye, and a broken feed must not read as a
player who does not play.

## The value formula, and why each factor is what it is

A player is worth his rest-of-season points above Replacement Level,
times a positional scarcity multiplier, times a roster-fit factor:

- Above Replacement Level. A player is priced against what the manager
  could have for nothing, not against zero: the projection at the
  position's cutoff rank. The rank is the number of players at the
  position who start across the league when every team starts its best
  lineup, flex and Superflex spots included (`LeagueShape`, counted by
  `LeagueStarters`), the same rank team depth and the waiver board
  read. A 12-team league with QB, SUPER_FLEX, two RB, two WR and one TE
  slot reads the 24th QB, RB and WR and the 12th TE when every manager
  starts a second quarterback at Superflex; a 10-team one-quarterback
  league reads the 10th QB. Before projections are read the rank falls
  back to one player for every dedicated starting slot, with Superflex
  counted at quarterback. That rank is read from the current week's
  table and multiplied by the weeks that are left, rather than summed
  week by week. Replacement Level is a line, not a person - the free
  agent who fills it is a different player every week, and none of them
  has a bye that matters, because the manager claims whoever plays. A
  manager who loses a
  player does not field nobody; he claims the best free agent there is.
  This is also what makes a fourth running back correctly cheap to a
  manager who already holds three: the points that put him above a free
  agent are the only points he can sell. A player under the line prices
  at zero and never below it, because the buyer can have that player for
  a waiver claim.
- Scarcity: TE 1.10, RB 1.05, WR 1.00, and QB 1.20 in a league that can
  start two quarterbacks (Superflex or two QB slots) or 1.00 in a league
  that starts one. The receiver is the yardstick because the receiver is
  the position the waiver wire answers best: a league always has a
  startable one free. A second quarterback slot makes every quarterback
  lost a starting slot that can't be refilled, which is the only reason
  the quarterback carries a premium. In a one-quarterback league a
  starter is always on the wire, so he carries none. Tight end sits next
  because the position runs dry below its first dozen.
- TE premium is not a scarcity factor. A league's `bonus_rec_te` reaches
  the value through `LeagueScoring`, which scores a tight end's projected
  catches with the bonus. The market values below don't model TE premium,
  so the answer says the rest-of-season numbers carry it.
- Roster fit: 1.10 when he walks into the optimal lineup of the roster
  reading him, 0.90 when somebody better at his position is already on
  that bench ahead of him, and 1.00 otherwise, which is the first man
  off the bench and real cover.

Fit is answered by the optimal lineup rather than by a count of players
at the position, because the flex slots decide it: a fourth receiver
starts in a league with two flex slots and does not in a league without
them. It runs the same `LineupOptimizer` the lineup tools already run,
so a trade and a start-sit call cannot disagree about who starts.

Every lineup in that arithmetic is filled out with replacement-level
players, one per position per starting slot. Leaving a slot empty would
price a lost starter as a total loss and make every trade away look
ruinous, when in fact the manager claims a free agent on the Tuesday.

## Four numbers, not two: each team is priced against its own roster

The trade is priced four times:

- the user's gain: what the arriving players are worth against the
  roster he would then hold;
- the user's cost: what the leaving players were worth against the
  roster he holds now;
- the partner's gain and the partner's cost, the same two questions
  asked of the partner's own roster.

Each side's net is its gain less its cost. The two nets are not mirrors
of each other and are not meant to be. A manager gives from a surplus
and receives at a hole, so the same two players can be worth more to
both teams than what each gives up - and both nets come out positive.
That is not a flaw in the arithmetic; it is the only reason anybody
ever agrees to a trade. A model that made one team's gain the other's
loss by construction could never explain a trade happening at all.

An earlier reading priced each player once, against whoever received
him, which forced the two nets to mirror. It was replaced on the user's
instruction, and the acceptance criterion was reopened to allow it.

ADR-0004 fixed that a team is judged the same way whichever team it is.
That still holds: the same formula, the same optimizer and the same
replacement ranks are used for both teams. What differs between them is
only the roster each is measured against, which is the whole point.

The leverage note reads both rosters through the same replacement-level
depth `get_team_roster` gives, rather than growing a second yardstick
for the team on the other side of the deal.

## Two measures: rest-of-season fit and market value

Everything above prices a trade by what the players do for each roster
over the weeks left. That is the rest-of-season fit. It can't say what
the other manager would accept, and it can't see past this season. The
market value (ADR-0011) answers both: what managers pay for each player
and pick in real trades, in the league's format. `TradeMarket` prices
both sides at market value through `MarketValuation`, so a keeper
league's keeper bonus and a dynasty league's dynasty values and pick
values are the same numbers `get_market_value` gives.

One measure decides the call, by the league's format, and the answer
names it (`drivenBy`) and says what the other measure shows
(`otherMeasure`):

- Redraft: the rest-of-season fit decides, because a redraft league
  plays for this season alone. The market value says whether the partner
  would likely accept.
- Dynasty and keeper: the market value decides, because a player's worth
  runs past this season and the rest-of-season numbers only see the
  weeks left. The fit says what the trade does for the user's lineup
  this year.

Both measures are banded by the same rule (`VerdictBand`), so they can
be read side by side. When the deciding measure is missing, for example
because FantasyCalc has never answered for this format, the other one
decides and the answer says so.

## Trade ideas use the same two measures

`suggest_trades` and the trade moves in the weaknesses answer name
offers: who to send one to, what the user gives, what he gets and why
the other manager would say yes. They don't grow a second valuation.
Every offer is priced by `TradeEvaluator.price`, the same arithmetic
`evaluate_trade` runs, against the same two-team basis, so asking
`evaluate_trade` about a suggested offer gives the same verdict, gap
and numbers. A search that priced offers its own way would sooner or
later suggest a trade the evaluator then calls a loss.

The search (`TradeOffers`) uses a quick estimate built from the same
parts, a player's points above Replacement Level times his scarcity
and his market value, only to choose which trades to price in full. The
full price decides:

- The user wins on the measure that decides his league. Where the
  market decides (dynasty and keeper), the win is at most a slight edge,
  because a clear edge at market value is a deal the partner weighs and
  turns down. In redraft the fit decides and the partner weighs the
  market, so the user's fit gain is not capped; the market keeps the
  offer fair to the partner instead.
- The partner would plausibly accept (`Acceptance`): a fair market price
  for him scores two points, and one point each when the trade helps his
  starting lineup, fills a thin position or spends a surplus of his,
  suits his direction (a contender gaining points, a rebuilding team
  gaining a pick), or he has traded this season. A manager who has made
  no move all season loses a point. Three points make a plausible yes.
- Every piece is held by the team giving it.

The default shapes follow the user's need: two of his pieces for one
starter at a position whose starters rank in the league's bottom third,
and one of his pieces for two at a position whose depth does. Any shape
he asks for is built, with no cap on pieces, and in dynasty and keeper
leagues his and the partner's draft picks are pieces like players.
Buy-low players on other teams come first as targets and sell-high
players on his team come first as chips. No player is held back.

Once trading is closed, by the deadline or because the league has
trades turned off, there are no offers. `suggest_trades` answers
with the weaknesses read, which says trades are closed and points to
waivers. Otto never sends or accepts a trade on Sleeper.

## The verdict is the user's, and only the user's

The Verdict Band is computed from the user's net alone. The partner's
net is reported beside it and feeds the leverage note, because it says
whether he would accept; it is never a reason to advise against a trade.

Otto must be able to say all four things plainly: good for you and good
for him, good for you and bad for him, even, and bad for you. The
second of those is the one worth writing down. A trade that is good for
the user and bad for the partner is still a trade the user should take.
The other manager is a grown adult who can read his own roster, and it
is not this assistant's business to protect him from a deal he offered.

The trade is the user's decision, so the verdict answers his question
and no one else's.

## Draft picks are priced at market value from the pick the team holds

A draft pick scores nothing this season, so the rest-of-season fit
prices it at zero and says why. Its price is its market value: FantasyCalc's
dynasty list, with DynastyProcess behind it. A redraft league starts over
every year, so the market puts no value on a pick there, and the answer
says so.

The pick a trade names is matched to a pick the giving team actually
holds (`HeldPicks`). Sleeper's `/v1/league/{id}/traded_picks` lists only
the picks that changed hands, so every other pick is still held by the
team it was issued to. When the team holds several picks of that year
and round, a pick the user placed ("2027 early 1st") selects the one that
falls there; otherwise the team's own pick wins and the answer names the
others. A pick the team doesn't hold is still priced, like a player
named on the wrong side, but the verdict drops to Medium and the answer
says whose pick it is now.

A pick falls where the team it was issued to finishes. A pick in next
year's draft is placed early, mid or late in its round from that team's
place in the standings today: the bottom third picks early and the top
third late. Picks further out, and any pick before a game is played,
carry no place, because the standings say nothing about them yet. When
the market has no price for the placed pick, the pick is priced without
its place.

## FAAB is not part of a trade

The user's league does not allow bidding money to move in a trade, and
his reason is a good one: whoever gives up more players replaces them
off the waiver wire for about a dollar, so FAAB in a trade is noise.

`TradeAsset.Faab` stays, because a user may still type "and $20 FAAB"
and the parser must not read that as a player it cannot find. It is
recognized and dropped. It is priced at nothing, carries no note, and
appears nowhere in the answer, unlike a draft pick, which is a real
thing leagues trade and Otto prices at market value.

## The band is a share of the user's larger side

The gap is the user's net divided by the larger of his own gain and his
own cost. Dividing by his gain alone would make the same trade read
differently depending on which way round he typed it, and dividing by
the sum of the two would halve every band. The partner's two numbers
never enter it.

- Inside 5%: even. The lean is stated, because the user asked, but the
  answer says in as many words that a coin flip is not a reason to act.
- 5% to 15%: a slight edge. Both boundaries fall here.
- Over 15%: a clear edge, at High confidence.

The band is decided from the gap rounded to the one decimal place the
answer prints, not from the raw quotient. A gap shown as 5.0% must not
be called even in one trade and a slight edge in the next; the reader
sees one number, so one number has to decide it.

ADR-0003 fixed that a comparison of two estimates rides at Medium.
A trade verdict at High is a deliberate exception to that, approved by
the user explicitly when the question was put to him. The reason is the
summing: `compare_players` weighs one week against one
week, where a projection's own error is the size of the answer. A trade
is weighed over every week left in the season, where the same per-week
error averages out, and a gap of more than 15% of the larger side is
larger than the error that is left. The two smaller bands stay at
Medium, which is where a one-week comparison sits.

## The net and the starting lineup answer two different questions

The answer also carries what each team's optimal starting lineup
projects over the rest of the season, before and after the trade. That
is the concrete consequence: what the team would actually score.

It counts no scarcity multiplier, so it can point the other way from
the priced net - a manager can improve his Sunday total and still have
sold the scarcer position too cheaply. The two are not in conflict and
the answer says so in as many words, because a reader who sees them
disagree without an explanation will read one of them as a bug.

## One shape for what a trade moves

A trade moves three kinds of thing, and Sleeper's transaction row says
so: players in `adds` and `drops`, picks in `draft_picks`, money in
`waiver_budget`. `TradeAsset` is the one type that holds all three,
whether or not this league trades all three.

The Ask lane parses what the user typed into it. The Alert lane for a
trade the league has already made (issue #31) maps a transaction row
into the same three cases rather than growing a second vocabulary for
the same three things. A system that can describe a trade one way in
chat and another way in a notification will eventually describe the same
trade two different ways to the same reader.

## The tool takes names, not a transaction id

`evaluate_trade` is asked about a trade that has not happened, so there
is no transaction to read. It takes the partner's name and the two
sides as the user typed them, resolves each player reference through the
one `NameMatch` rule ADR-0003 fixed, and refuses rather than guesses
when a reference is ambiguous.

Each player on one side is priced as the one player moving: the rest of
his own side comes off the roster he is read against. Two backs sent
together must not each be called buried behind the other when they both
leave.

A trade that names a player the team giving him up does not hold is not
a trade either manager could agree to. It is still priced, because the
user usually wants to be shown which player he means, but the verdict
confidence drops to Medium and the answer says so. A player carries his
full price wherever he is named, so leaving this alone would let a
mistyped side buy a High-confidence verdict for a deal that cannot
happen.

The same cap covers the two other ways a verdict could state more than
it knows. A side that names the same player twice, or a player who
appears on both sides, is refused outright: there is only one of him,
and no arithmetic over two copies of him means anything. A side that
holds nothing priceable at all is still reported, but never at High,
because the verdict is blind to half of it. On the rest-of-season fit
that covers a side holding only a draft pick, only bidding money, and a
side whose only player is one the remaining weeks do not project. On
market value it covers a side holding nothing the market lists. A
player Otto cannot put a number on is invisible to a verdict, whatever
the reason.

A player named on the wrong side - one the partner does not roster, or
one the user does not - is still priced, with a note saying whose roster
he is actually on. The user asking about a player he has misremembered
wants to be told which player he means, not handed an error.
