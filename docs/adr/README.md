# Decision records

Each file here records one design decision: the problem, what was chosen, and what was turned down. A record describes Otto as it was on its date, and a later change is added as an "Amended" note. For how Otto works today, read [How Otto is built](../architecture.md).

Two records share the number 0008, because they were written on the same day. They keep it so that older links still work.

| Record | What it decides |
| --- | --- |
| [0001](0001-lineup-guardrail-alert-semantics.md) | When a lineup problem is worth an alert, and what the alert may say |
| [0002](0002-ask-loop-semantics.md) | How chat questions are answered from stored data |
| [0003](0003-player-analysis-and-nflverse.md) | How player stats are read from nflverse and analyzed |
| [0004](0004-league-awareness.md) | How Otto reads trades, drops and standings in your league |
| [0005](0005-watchlist-and-settings-by-chat.md) | How the watchlist and settings work from chat |
| [0006](0006-waivers-and-faab.md) | How waiver targets are ranked and bids are set |
| [0007](0007-local-telegram-delivery.md) | How Otto receives Telegram messages when it runs on your computer |
| [0008](0008-aws-deployment.md) | How Otto runs on AWS |
| [0008](0008-trade-evaluation.md) | How a trade is priced and judged |
| [0009](0009-deploy-on-merge.md) | Why merging to `main` deploys |
| [0010](0010-alert-delivery-outbox.md) | What happens when Otto stops partway through sending an alert |
| [0011](0011-player-market-values.md) | Where trade-market values come from |
| [0012](0012-follow-every-league.md) | How one Otto follows several leagues |
| [0013](0013-estimates-from-free-data.md) | When an estimate is close enough to show |
| [0014](0014-game-day-weather.md) | Where the weather comes from and which weather matters |
| [0015](0015-model-call-traces.md) | What is kept about each model call, and for how long |
| [0016](0016-playoff-odds.md) | How playoff odds are worked out |
