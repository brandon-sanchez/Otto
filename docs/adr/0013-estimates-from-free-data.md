# ADR-0013: Estimates of what free data leaves out

Status: accepted (2026-12-29, issues #354 and #355)

No free source publishes a player's routes during the season. nflverse's `pbp_participation` lists who was on the field for each play, but each season's file arrives after the Super Bowl. Otto estimates the missing figures from data it already downloads every week.

## What an estimate has to pass

Each estimate is fitted on the 2023 and 2024 seasons and scored on 2025, a season it was not fitted on. The error it may have is fixed before the 2025 score is known, and doesn't move afterwards:

- A figure is shown when nine in ten players land within 10% of the participation file.
- A range is shown when nine in ten land within 15%.
- Anything worse is left out, and Otto says why.

Finished seasons supply only the weights and those limits. No player's or team's past usage is given as this season's.

## Routes

The estimate is how many pass plays a player was on the field for. It starts from his snaps times his team's share of dropbacks, then uses two facts that bound the answer. A carry is never on a dropback, so his pass plays can't exceed his snaps minus his carries. He also can't be on the field for more runs than his team ran. His targets, and how often he is targeted, close most of the remaining gap for tight ends and backs.

The participation file can't tell a route from a block. Its `route` column names only the targeted receiver's route. So every estimate is an upper bound on routes, a lower bound on targets and yards per route, and says so.

Over a season of at least four games:

| Position | Estimated routes a game | Shown as | Players in 2025 | 90% within | Without the correction |
| --- | --- | --- | --- | --- | --- |
| WR | 18 or more | figure | 109 | 8.3% | 13.9% |
| WR | 12 to 18 | range | 34 | 13.1% | 17.3% |
| TE | 25 or more | figure | 25 | 8.0% | 12.0% |
| TE | 18 to 25 | range | 11 | 10.2% | 27.0% |
| RB | 20 or more | figure | 23 | 9.1% | 12.1% |
| RB | 15 to 20 | range | 20 | 14.5% | 22.3% |

For the players shown as a figure, that is within 0.02 targets per route and 0.13 yards per route.

Those errors are for the season so far. Over his last four games, receivers missed the 10% limit (10.8%) and so did backs (11.3%), so any shorter span is shown as a range for every position. Part-time players missed the 15% limit over three games (17% to 19%), so they need four. A single game is a range of five routes either way, which held for nine in ten games, and has too few routes for a per-route rate.

The snap counts come from nflverse's `snap_counts_new` file, not from Pro Football Reference.

## Personnel groupings

A grouping is named by its backs and tight ends: 11 is one back, one tight end and three receivers. Otto estimates how often a team uses each one from how the snaps in a game were split between receivers, tight ends, backs and fullbacks. FTN's charting added nothing to that split when tested, so it isn't used. A sixth lineman is what the other positions leave unfilled.

Rates are in percentage points, so these limits were set in points too: a figure within 8 and a range within 12 for 11 and 12, and 4 and 6 for the rarer groupings. The error also had to be at most 60% of what the league average alone would give. Over every 2025 team with at least three games so far (480 team-weeks):

| Grouping | 90% within | Error against the league average's | Shown as |
| --- | --- | --- | --- |
| 11 | 8.4 points | 37% | range, 10 points either way |
| 12 | 9.9 points | 58% | range, 10 points either way, below 40% two or three tight ends |
| 13 | 4.3 points | 66% | not shown |
| 21 | 5.5 points | 33% | range, 11 points either way, at 10% and over |
| Two or three tight ends | 7.4 points | 34% | figure, or a range of 13 points either way at 40% and over |
| Sixth lineman | 1.9 points | 26% | figure |

Two of these are less close where they are shown than over every team. Nine in ten 21 estimates of 10% or more were within 10.4 points, and nine in ten estimates of two or three tight ends at 40% or more were within 12.6. Both miss the limits above. This was measured after the 2025 score, and Otto widened the two ranges to match instead of dropping them, because a wide range still tells a team that leans on these groupings from an average one.

The split can't tell two tight ends from three. For a team that used two or three on an estimated 40% of plays or more, the 12 estimate was off by over 16 points, so Otto leaves it out there. This limit was added after the 2025 score, and only hides more.

A player's own share of the snaps in each grouping can't be estimated this way. To cover nine in ten players the error had to reach 12 to 38 points, depending on position and grouping, and for backs his overall snap share did as well. Three plain statements did hold, for at least nine in ten players over four games and over the season:

- A receiver who plays 85% of snaps or more stays on for at least half of the plays in 12 (all 21 players over four games).
- A receiver who plays under 55% is off for at least half of them (93%).
- A tight end who plays 75% or more is on for at least half of the plays in 11 and in 12 (all 17).

Everyone else gets "unknown". A fourth statement, that a tight end under 40% is rarely on in 11, held for 89% and isn't made. Nor does Otto say that a grouping would gain or cost a player snaps. On the 2023 and 2024 seasons, the best such rule held for only 88% of players over four games.

### When the games counted start over

A game counts half as much as one four games later. The games counted start over when the average rate of 11, or of two or three tight ends, moves by 20 points or more between two stretches of at least three games and the move is three times the noise between games.

Starting over keeps a team's old habits out of its present mix, but it doesn't predict better. In 2025 the full season came closer to a team's next three games than the restarted window did in six of ten cases. So the answer also gives the mix before the change, and says that changes this sharp have often faded.

A new head coach doesn't start them over. An interim coach often keeps the same scheme, and dropping the earlier games would leave no estimate for his first two. If the groupings change sharply under him, the count starts over once he has coached three games.

Two limits are known. The sharp-change rule compares the games before one point with all the games after it, so a second sharp change in a season can hide both, and every game counts. The estimate also runs up to 24 points low on 11 in a game built on three tight ends, as the Rams played late in 2025.
