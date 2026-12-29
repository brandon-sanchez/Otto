# ADR-0014: Game-day weather comes from Open-Meteo, and code decides what matters

Status: accepted

Wind, heavy rain, snow and extreme cold change how a game is played. This ADR records where Otto gets the forecast, which games it reads and which weather it mentions.

## Source

**Open-Meteo's free forecast API** (`https://api.open-meteo.com/v1/forecast`) needs no key. [Its terms](https://open-meteo.com/en/terms) allow non-commercial use, under 10,000 calls a day, and ask for CC BY 4.0 credit. Otto is a private bot for one person, with no ads or subscriptions. The chat message and the README both credit Open-Meteo. Charging for Otto would need a paid plan.

Figures are read in the API's default units and converted in code. An answer in any other unit is refused.

## Which games

The hourly `game-weather` job reads every outdoor game in the last day before its kickoff, all in one request. A day with no such game costs no request. That is at most 24 requests a day.

`Venues` holds each stadium's coordinates and roof, by nflverse stadium id. A fixed roof needs no forecast. For a roof that opens, the schedule's `roof` column decides. That column is blank until nflverse fills it in, and a blank means unknown. The column isn't trusted for other stadiums, because it lists open-air ones in Melbourne, Munich and Paris as domes.

nflverse often files a neutral-site game under the home team's own stadium: a 2026 game at Tottenham carries Jacksonville's id. A neutral game with a home team's stadium id is therefore unknown.

## What matters

A game's forecast covers the hours it is played in, about three from kickoff. Otto mentions only:

| Weather | From |
| --- | --- |
| Sustained wind | 15 mph |
| Rain during the game | 0.5 inches |
| Snow during the game | 1 inch |
| Cold | 20°F or below |

`Forecast` holds these limits. Anything milder adds nothing to the evidence, so the model never sees it.

## A failure costs only the forecast

The Check and the chat read the stored forecasts and never call Open-Meteo. When the job's request fails, the last forecast stays in use until it is 6 hours old. After that the weather is unknown, and the evidence says why. The operator hears about the outage, and the user doesn't.

The job shares the one scheduled function with the Check, so its request is limited to 5 seconds to connect and 5 to answer. At worst one Check starts a minute late.

Forecasts change hourly, and an alert's wording is written again when its evidence changes. Weather is therefore left out of alert evidence and reaches only the chat's start/sit answers.
