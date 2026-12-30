# ADR-0015: Traces of model calls

Status: accepted (2026-12-29, issue #366)

Otto's prompts can only be improved from real use if Otto keeps how each model call went. A trace is the saved story of one question or alert, made of small objects that share an id.

## Traces live in a bucket of their own

Decision Records are locked for years and never expire. A trace is the opposite: it is useful for a season, it must go on a set schedule, and it must go at once when the owner asks. So traces go to a third bucket with no Object Lock and no versions, where an expired or deleted object is gone.

| Prefix | What it holds | Kept for |
| --- | --- | --- |
| `calls/` | One record for each model call | 365 days |
| `chat-text/` | What was said in each chat answer | 30 days |
| `unhelpful/` | Which chat answers the user marked as not helpful | 365 days |

The scheduled function and the webhook may add objects and may not read, list or delete them. Only the account deletion function may list and delete them. The owner reads them with their own AWS sign-in, and a command prints how each prompt version has done ([guide](../improving-prompts.md)).

On a laptop, traces are files under `<storageDir>/traces`. Each write, of any kind, deletes every day that is past its time.

## What a call record says

Every model call leaves one record, whether it answers, fails or runs out of time. That covers chat, fact-checked advice, waiver boards and alert wording.

- The trace id and the call's place in it. One chat message is one trace, including any advice its tools ask a model for.
- The prompt's name and version, the app version, the provider, the model asked for and the model that answered.
- The provider's own token counts, and the same counts made comparable. Claude leaves cached tokens out of its input count and Gemini leaves its thinking out of its output count, so both are added back.
- The cost, with the day its prices took effect. Prices are a list in `ModelPrices`. A model with no price there has no cost.
- How long it took, how it ended, a short code for each failed check, and each chat tool's name, time and result.

A call record holds no prompt, reply or chat text. A fact-checked call names its run, whose Decision Record has the full text. A waiver board left for a later Check records nothing, so its calls name a run with no record.

The field names follow OpenTelemetry's names for AI calls. Those names are still changing, so `ModelCall` and `TokenUse` are the only places that spell them.

## Chat text is kept for 30 days and can be turned off

A Decision Record already holds the full text of fact-checked advice, but nothing else keeps the text of a chat answer. Each one is saved with everything needed to run it again: the prompt's name and version, every message the model was sent, each tool call with its arguments and result, and the reply. A question about several leagues saves one for each league. Credentials are taken out first, the same way as in a Decision Record.

It is on until the user sends `/savechats off`, which code reads before any model does. The setting is stored before the reply says it changed, and it is read behind the answer, so it never holds one up. The setting covers every league. If it cannot be read, nothing is saved. Turning it off stops new saves, and what is already saved goes within 30 days or at once with `/deleteaccount`.

## The user can say an answer did not help

Every chat answer a model wrote has a "Not helpful" button. A tap saves the answer's trace id and league with no text, so it works with chat saving turned off. Alerts have no such button, because Ignore and Mute already say it. The tap waits for the save, so the user is told whether it was kept.

## Saving never holds up an answer

A save runs on its own thread. If it fails, Otto logs a warning and carries on. Lambda freezes a function between runs, so each run waits up to three seconds for its saves after the answers and alerts have gone out.

## Cost

A record is about 1 KB. At 200 model calls a day, that is 6,000 writes a month, about $0.03 at $0.005 per 1,000 writes, and about 70 MB after a year, less than $0.01 a month to store. A saved chat answer is about 30 KB with its tool results. At 50 a day, that is 1,500 writes and about 45 MB held at a time, about $0.01 a month. The $20 budget does not change.
