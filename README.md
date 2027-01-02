# Otto

[![Build and deploy](https://github.com/brandon-sanchez/Otto/actions/workflows/deploy.yml/badge.svg)](https://github.com/brandon-sanchez/Otto/actions/workflows/deploy.yml)

A fantasy football assistant for every Sleeper league you play in. It watches your teams, texts you on Telegram when something needs doing, and answers questions in plain language.

Sleeper tells you a starter is out when you remember to open the app. Otto tells you before kickoff.

Each copy of Otto serves one person: one Sleeper account and one Telegram chat. To use it, run your own, on your computer or on AWS. See [Set it up](#set-it-up).

## What it does

- **Texts you first.** A starter ruled out, a starter or defense on bye, an empty slot before lock, or a bench player projecting better than the one you started.
- **Helps with player decisions.** When any player on your roster changes status, Otto picks one move from the ones Sleeper allows in your league: keep him, move him to or from IR or the taxi squad, drop him, or drop someone else to make room or add a free agent.
- **Plans your waivers.** The evening before claims are due, a board of the free agents worth a claim, best five first, with the evidence behind each one, what to bid out of the FAAB you have left, and who to drop when your roster is full. When no pickup would help, it tells you to hold and save your budget.
- **Watches the league.** Trades, notable drops, and changes to players on your watchlist: claimed, dropped, trending or projected differently.
- **Answers questions.** Your lineup, where your team is thin, whether a trade is fair, who to buy low, a player's ceiling and stats, and more. See [Ask it anything](#ask-it-anything).

## Code computes the numbers, the model explains them

Java computes the numbers Otto works from: projections, ranks, trade values, the limits on a FAAB bid and the list of legal lineup moves. The model reads those facts and writes the words. It also picks the waiver bid, inside those limits.

Advice the model writes gets one more step. The facts go to the model as an evidence bundle, and a step called the Advice Check holds the reply against that bundle: every player name, number, rank, dollar amount and recommended move. A reply that fails gets one correction attempt. If that fails too, Otto doesn't send it. In its place, an urgent alert or a status change goes out as plain facts that code writes. The Advice Check covers lineup alerts, player decisions, the waiver board, and chat answers about your lineup, two players compared, your team, trade ideas, trade values, buy-lows, ceilings, stats and habits.

Some messages skip that check. Code writes every word of some, such as playoff odds, injury outlooks and contract lengths. The model words others from computed facts without the check, such as standings, waiver questions, the price of a trade you describe, and alerts about your watchlist. When a question takes more than one tool, the model also combines the results in its own words, and that reply isn't checked again.

When OpenAI is down, Otto asks Anthropic Claude, then Google Gemini, if you gave it their keys. When every model fails, urgent alerts go out as plain facts that code writes, and advice that can't be checked is held back. A bench swap isn't sent, and the waiver board is replaced by a short note saying why.

## How it's built

Java 25, Spring Boot, Spring AI and Maven, running as AWS Lambda functions. A scheduled function runs the Check once a minute: it reads Sleeper, compares the new snapshot with the last one, finds problems and sends alerts. A second function behind a Lambda function URL answers Telegram. State lives in S3 and DynamoDB, and secrets in Parameter Store. If the Check stops, an alarm emails you.

[docs/architecture.md](docs/architecture.md) explains the design with diagrams, [docs/adr/](docs/adr/README.md) records each major decision, and [docs/improving-prompts.md](docs/improving-prompts.md) shows how to measure and test a prompt change.

```sh
mvn package                 # builds the Lambda zip and runs the app's tests
mvn -f infra/pom.xml test   # tests the AWS stack, and needs that zip
```

No test in the normal build touches the network or spends a token. Stub servers play Sleeper, Telegram, nflverse, the team sites, FantasyCalc, Open-Meteo and the model.

## What it won't do

- **Change your lineup.** Sleeper's API is read-only, so Otto tells you and you tap. It checks a later snapshot to confirm the problem is gone.
- **Guess.** If a source is down it says so, rather than filling the gap with a zero. If no source gives an injury timeline, Otto says it doesn't know.
- **Nag.** One alert per problem, and one last warning in the 30 minutes before that player's game locks. When you fix it, a short note says so. Mute anything you would rather not hear.
- **Talk during your draft.** Roster alerts stay off until the league is in season. The one exception is a note about an aging dynasty player, in the table below.
- **Send or accept a trade.** It suggests offers. You send them.

## When it texts you

| Something happens | Otto texts |
| --- | --- |
| A player on your roster changes status | Yes, with the one move it recommends |
| A starting slot is empty, its player is ruled out, or its player or defense is on bye | Yes, before that slot locks |
| A bench player projects at least 1 point more than a starter (you can change the margin) | Yes, when the swap holds up |
| A team's own injury report says something Sleeper doesn't show yet | Yes |
| A healthy player's role shrinks, in the news or in his snaps | Yes |
| A running back, receiver or tight end on your roster is traded to another NFL team | Yes, if it means someone else should start this week, or that he should |
| A player on your roster goes on injured reserve and a free agent takes over his work | Yes, once his team has played without him, if that free agent would start for you or clearly beats your weakest bench player. It also says who to start this week, which may be someone already on your bench |
| Your player's NFL team signs someone who takes over his work, and that player is a free agent in your league | Yes, if he's projected to clearly outscore your player this week |
| Before the season, a dynasty player past his prime gets a new teammate who was nearly as busy last season | Yes, once, even before your league's draft |
| In a keeper league's last week, a player you have scores clearly more with the NFL team he joined this year | Yes, if he's worth more than keeping him costs |
| A Questionable starter plays Sunday night or later, and nobody on your bench plays late enough to replace him | Yes, once his team's final injury report is out, naming a free agent who does. Not if he practiced in full, because then he usually plays |
| It is the evening before waiver claims are due | Yes, the waiver board |
| Another manager claims, or drops, a player on your watchlist | Yes |
| Anyone in the league trades, including commissioner edits | Yes |
| The commissioner takes a player off your roster | Yes |
| Another manager drops a top-24 running back or receiver, or a top-12 quarterback or tight end, in this week's projections (cutoffs you can change) | Yes |
| The same problem, an hour later | No, once when found and once before lock |
| You tapped **Done** | Otto checks the fix shows up in Sleeper. If it hasn't after 20 minutes, Otto says so once, and still warns you before lock |
| You tapped **Ignore** | No more about it, unless your lineup is still illegal before lock or his status gets worse |
| Anything you muted | No |

Every alert has **Done**, **Ignore** and **Mute** buttons. A waiver board with more than five options adds **View all options**.

## What it looks like

The examples here and in the next section use Otto's real message formats with sample players and numbers. Messages go out as Telegram HTML, so the bold parts really are bold and nothing shows stray `**` marks. Code writes the fixed parts, such as the headline, the rank lines, the bid line and the lineup, and the model writes the short reason around them. Each colored dot means one thing everywhere: 🟢 good news, 🟡 fair, 🟠 worrying, 🔴 bad news, and health is never green. (Bold is lost inside the code blocks below.)

A player decision when a starter gets hurt:

```text
🔴 Christian McCaffrey is now Out

Move Christian McCaffrey to IR and start Josh Jacobs at RB.
He's expected to miss about four weeks with a hamstring strain, and IR
keeps him without using a roster spot.

[Done] [Ignore] [Mute]
```

One entry on the waiver board, with the reasoning folded into a quote you tap to open:

```text
Your waiver options

A pickup stands out this week, and a receiver is worth a claim behind him.

1. Bucky Irving · RB, TB
💰 Bid $9 (range $7–12)
➖ Drop: Rachaad White
│ Bucky Irving played 71% of offensive snaps in his latest game, and his
│ coach named him the starter. He projects 19.0 points this week.

[Done] [Ignore] [Mute]
[View all options]
```

## Ask it anything

The chat model picks from 38 tools, each one a piece of Java that computes the answer. Answers lead with exactly what you asked.

```text
you:  where does Bucky Irving rank

otto: Bucky Irving's season ranks among RBs (weeks 1–10)
      🟢 Carries per game: 4th of 79 (18.6)
      🟡 Target share: 16th of 60 (12%)
```

```text
you:  what was Isaiah Likely's snap share last week

otto: Isaiah Likely played 88% of snaps in week 10 (57 snaps).
      🟡 Snap share: 13th of 143 (76%)
```

```text
you:  who should I start this week

otto: ⬆️ Start Josh Jacobs over James Cook, +3.5 points
      Projected 145.0 → 148.5

      Here's your week 2 lineup with that move:

      ----- STARTERS -----
      QB: Josh Allen 24.1
      RB: Josh Jacobs 16.5 ⬆️
      WR: Justin Jefferson 19.0
      ...
      ----- BENCH -----
      RB: James Cook 13.0 ⬇️
      QB: Patrick Mahomes 22.0 💤 BYE
      ...
```

```text
you:  is Jefferson for Bijan a good trade

otto: ⚖️ Slight edge for you
      You give: Bijan Robinson
      You get: Justin Jefferson
      🟢 Your lineup: +2.1 points a week
      ...
```

```text
you:  what are my team's weaknesses

otto: Strong at QB and TE, thin at running back, with more receivers than
      you can start.

      🟢 QB: 1st of 4 (strong)
      🔴 RB: 4th of 4 (thin)
      🟡 WR: 6 for 4 spots (surplus)
      🟢 TE: 1st of 4 (strong)

      • Claim a running back off waivers: the best one averages 13.0 points
        a game and would be 2nd among your RBs.
```

```text
you:  how good is the Bears' offensive line

otto: CHI offensive line (weeks 1 to 18 of 2025)
      🟢 Sack rate allowed: 7th of 32 (3%, on 640 dropbacks)
      🟢 Quarterback hit or sacked: 2nd of 32 (11%, on 640 dropbacks)
      🟢 Runs stuffed for no gain or a loss: 8th of 32 (15%, on 450 carries)
      🟢 Line yards per carry: 3rd of 32 (3.3, on 450 carries)
      ...
      Weeks 15 to 18: sacks 1%, hits or sacks 11%, runs stuffed 15%, ...
```

```text
you:  who should I buy low

otto: 📉 Buy low: George Pickens, 4.6 points a game below his usage
      His targets held while his value fell 18% this month.
      📈 Sell high: Jaxon Smith-Njigba, 12.5 points a game above his usage
      Expect about 22.2 a game from here.
```

You can ask about:

- **Your lineup.** The best lineup for this week or a later one, one player or another at flex, and what a change would do to your projected total. When a starter is Questionable, it says how likely he is to play, going by how much he practiced, and who can still replace him at kickoff.
- **Waivers.** The best free agents at a position, who to drop for one, and what to bid. "Focus on TE this week" steers the next waiver board.
- **Your team.** Where it is strong or thin against every team in the league, with numbers, and up to three moves to fix it. Whether you are contending or rebuilding, and every other team's direction. If Otto has your direction wrong, tell it, as in "we're rebuilding", and its advice changes to match.
- **Trades.** Whether a trade is fair, priced two ways: what it does for each roster this season, and what both sides are worth on the trade market. Named offers to send to named managers, with why each one would say yes. Near and after the deadline, answers say whether trading is still open. When a trade really changes your chance of making the playoffs, it says so.
- **Buy low, sell high.** Players whose usage held while their points slumped, players scoring above what their usage is worth, and whether to trade for an injured player. If your dynasty team is rebuilding, that covers waiting a year for a star who is out for the season, on your team or someone else's.
- **Players and stats.** News, ceiling and floor, snap share, target share, air yards, average depth of target, estimated routes with targets and yards per route, how often his team is estimated to use each personnel grouping, explosive plays, third-down, two-minute and goal-line roles, a quarterback's EPA per dropback and completion rate over expected, Next Gen Stats, where a player ranks, the top 10 (or up to 50) at any stat, a team's usage by position, and how pass-heavy it is. How a player is used by formation (play-action targets, under-center carries, yards a carry against a loaded box), and how much a team uses motion, play action, run-pass options and each formation.
- **Drafts and rookies.** Who to take with a pick in your league's draft, weighing the best player left against what your team needs, and what changes if you trade back. Which rookies are getting the ball more and play where you're short.
- **Last week.** Why a player had a bad week, and what to do about it. Which play or player decided your matchup, and your worst beat of the season.
- **NFL trades.** Whether a trade has helped or hurt a player, comparing his work and points with his old team and his new one. Asking "why?" after a roster move message gets the numbers behind it.
- **Injuries.** How likely a Questionable player is to play, and whether to hold, drop or stash someone who's out. It goes by the news first, then by how long players with the same injury have usually missed, and says so when it has too little to go on. Asking "why?" gets the numbers behind it.
- **Trends.** A player's snap share, target share, carry share or fantasy points week by week, with byes marked, and whether his role is growing or it's too early to say.
- **Matchups.** How a defense ranks against a position, how often it blitzes, gets to the quarterback and stops the run, which of its starters are out, how good a team's offensive line is, and how hard a team's remaining schedule is.
- **Game totals.** Which of your games betting markets expect to be high scoring, and how many points each team is implied for.
- **Weather.** Which of your outdoor games has wind, heavy rain, snow or extreme cold in the forecast. Otto reads it hourly in the last day before kickoff.
- **The playoffs.** Your chance of making them, which game left matters most, and what to do if it's a long shot. Leagues with divisions, best ball or median games get your place in the standings instead, because the odds haven't been tested on them.
- **The league.** Standings, who has clinched or is out, and another manager's roster.
- **Your habits.** Points you left on your bench, and how following or overriding Otto's advice turned out. Otto only brings this up when you ask.
- **Contracts.** How long an NFL player is signed for, when he becomes a free agent, and whether his team might use the franchise tag to keep him. In dynasty and keeper leagues, whether to sell a starter before his deal runs out, which of two players to keep, and which side of an even one-for-one trade is safer.
- **Keeper costs.** What keeping a player costs next season, using the keeper rule you tell it.
- **Settings.** Your watchlist, mutes, alert switches, the bench-swap margin and your largest waiver bid.

Simple questions get a line or two, one fact to a line, and answers like a lineup or a team breakdown take the space they need. Reply "why" or "more" for the full reasoning behind one.

## Every league you play in

Otto follows every Sleeper league your account is in this season, and picks up a league you join within six hours. Each league keeps its own settings, mutes and alerts. Best-ball leagues are left out, because Sleeper sets those lineups itself, unless you name one as the league Otto follows first.

When Otto follows more than one league, every message about one league starts with a "🏈 **league name**" line. A question goes to the league you name ("in my dynasty league"), or to the league the chat was last about. If neither is clear and the answer depends on the league, Otto asks which one. "In all my leagues" answers once per league.

- `/leagues` lists the leagues Otto follows.
- "Leave out the office league" stops alerts and answers for one league. "Bring back the office league" undoes it.
- The **Not helpful** button under an answer marks it as one Otto should do better on.
- `/savechats` says whether Otto saves your chats. It keeps them for 30 days to learn which answers need work. `/savechats off` stops it.
- `/deleteaccount` deletes your saved advice history and chats, after you confirm.

It handles redraft, keeper and dynasty leagues, Superflex and two-quarterback lineups, TE premium scoring, IR and taxi squads, and FAAB.

## Where the data comes from

Every source is free.

- **Sleeper.** Leagues, rosters, matchups, transactions, projections, stats, player news and trending adds.
- **nflverse.** Play-by-play and who was on the field for each play, weekly stats, snap counts, depth charts, weekly rosters, injury reports, NFL transactions and the schedule with its betting lines, plus the Next Gen Stats, FTN charting and contract files it publishes. The contracts come from [OverTheCap](https://overthecap.com). FTN's charting is free to use with credit under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Snap counts come from its `snap_counts_new` file, not the one built from Pro Football Reference. Otto reads no Pro Football Reference stats, because that site's terms rule out using them to prompt an AI model.
- **ffverse.** Expected fantasy points, which say what a player's targets and carries are usually worth, from its [ffopportunity](https://github.com/ffverse/ffopportunity) project.
- **FantasyCalc.** Trade-market values from real trades, read once a day, with **DynastyProcess** as the backup for dynasty values. DynastyProcess also publishes the table that matches player ids across sources.
- **Open-Meteo.** [Weather data by Open-Meteo.com](https://open-meteo.com/), licensed [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Its free API is for non-commercial use.
- **NFL team sites.** Each team's own injury reports and inactives, read from its news feed.

## Set it up

You need a Sleeper account, a Telegram bot from BotFather, and an OpenAI key. Anthropic and Gemini keys are optional fallbacks: add `ANTHROPIC_API_KEY` or `GEMINI_API_KEY` to `.env` to use them.

**1.** Clone the repo and copy the env file. Fill in the bot token, the OpenAI key and a webhook secret, which can be any text when you run Otto locally. The chat id comes in step 4.

```sh
git clone https://github.com/brandon-sanchez/Otto.git
cd Otto
cp .env.example .env
```

**2.** Tell Otto who you are on Sleeper. Find your user id, then set `otto.user-id` to it in `src/main/resources/application.yml`. Set `otto.league-id` to the league Otto follows first. The second command lists your leagues for the 2026 season. Otto finds your other leagues from your user id.

```sh
curl -s "https://api.sleeper.app/v1/user/YOUR_SLEEPER_USERNAME" | jq -r '.user_id'
curl -s "https://api.sleeper.app/v1/user/YOUR_USER_ID/leagues/nfl/2026" | jq -r '.[] | .league_id + "  " + .name'
```

**3.** Clear any webhook on the bot. Telegram allows one reader at a time, and locally Otto is it.

```sh
set -a; source .env; set +a
curl -s "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/deleteWebhook"
```

**4.** Message your bot once, then put the chat id it reports into `.env`.

```sh
curl -s "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/getUpdates" | jq '.result[].message.chat.id'
```

**5.** Run it. You need JDK 25 and Maven. Load `.env` again, because step 4 changed it.

```sh
set -a; source .env; set +a
SPRING_PROFILES_ACTIVE=local mvn spring-boot:run
```

Now text the bot. It answers in the same chat, and the buttons under an alert work from your phone.

## Run it in the cloud

One CDK stack holds the whole assistant on AWS, and a second small one lets GitHub Actions deploy it. [docs/deploy.md](docs/deploy.md) has the steps: store your keys, deploy by hand, let GitHub Actions deploy to your account, then point Telegram at it. After that, every merge to `main` deploys.
