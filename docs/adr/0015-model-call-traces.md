# ADR-0015: Traces of model calls

Status: accepted (2026-12-29, issue #366)

Otto's prompts can only be improved from real use if Otto keeps how each model call went. A trace is the saved story of one question or alert, made of small objects that share an id.

## Traces live in a bucket of their own

Decision Records are locked for years and never expire. A trace is the opposite: it is useful for a season, it must go on a set schedule, and it must go at once when the owner asks. So traces go to a third bucket with no Object Lock and no versions, where an expired or deleted object is gone.

| Prefix | What it holds | Kept for |
| --- | --- | --- |
| `calls/` | One record for each model call | 365 days |

The scheduled function and the webhook may add objects and may not read, list or delete them. Only the account deletion function may list and delete them. The owner reads them with their own AWS sign-in.

On a laptop, traces are files under `<storageDir>/traces`, and nothing expires them.

## Cost

A record is about 1 KB. At 200 model calls a day, that is 6,000 writes a month, about $0.03 at $0.005 per 1,000 writes, and about 70 MB after a year, less than $0.01 a month to store. The $20 budget does not change.
