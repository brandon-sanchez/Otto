# ADR-0016: Playoff odds from playing out the season

Status: accepted (2026-12-30, issue #397)

Sleeper's standings show who is ahead today. They don't show how hard the games left are or how much one of them matters. Otto answers "am I making the playoffs?" by playing out the rest of the league's real schedule 10,000 times.

## How a run works

A team's expected score each week starts at the league's average so far. Half of what moves it is how its best lineup projects that week, and half is how it has scored this season, with an average team's scoring mixed in for four weeks. Scores then swing as much as they have in that league.

Each team also gets one error of about 8 points that lasts the whole run, because a projection that is wrong about a team tends to stay wrong. The most wins get in, and points scored breaks ties.

A player's projection is his average over his last three projected games. He is left out in his bye week, when he is ruled out for the next game, and for the rest of the season when he is on IR or PUP.

## Why this method

It was replayed over 288 finished Sleeper leagues, 19,332 forecasts in all. The Brier score is the average squared miss, so lower is better:

| Method | Brier score |
| --- | --- |
| Projections and scoring together | 0.106 |
| Projections alone | 0.110 |
| Scoring alone | 0.114 |
| Every game a coin flip | 0.118 |
| Today's standings | 0.172 |

When it said 6 times out of 10, those teams made it 61% of the time. At 1 in 10 they made it 8% of the time, and at 9 in 10 it was 91%. That is close enough for tenths and no closer, so Otto never gives a percentage.

The replay couldn't see who was hurt at the time, so leaving out ruled-out and IR players hasn't been tested.

## When there are no odds

Otto gives the user's place in the standings, and says why, when the league:

- has divisions, best ball or median games
- has an odd number of teams, or started after week 1
- has a lineup spot Otto can't project, such as a defensive player
- has a result that doesn't match its scores, as after a commissioner's change

Before week 3 it says it's too early. The replay started there. A league that starts later than week 1 hears that it hasn't started until its own first game.

Once the regular season is over, every league gets the result from Sleeper's playoff bracket instead, including the ones that never get odds. Otto says a team missed the playoffs only when the bracket names every team that got in, and says a team is out only when no game left could still be theirs. Until then it says what it can't tell yet.

## Which game is the big one

The game with the largest gap between the user's chance after a win and after a loss. It is named only when that gap is at least 2 in 10 and clearly wider than any other game's. Early in the season usually no game stands out, and in the last two or three weeks about half the time one does.

## What a trade does to the odds

The season is played out twice on the same luck, once with today's rosters and once with both teams' rosters after the trade. The trade answer mentions the change only when it moves the chance by at least 1 in 20 and to a different number out of 10. That is over ten times what another set of runs moves it by, so what it mentions is the trade and not luck.

Reading a whole season takes about 2 seconds the first time, and both simulations together take well under a second. A chat answer has 45.
