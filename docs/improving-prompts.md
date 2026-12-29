# Improving Otto's prompts

Otto keeps a record of every model call, so a prompt can be changed because of what went wrong in real use. [ADR-0015](adr/0015-model-call-traces.md) says what is kept and for how long.

## See how the prompts are doing

**1.** Copy the traces to your computer. The bucket's name is the `TracesBucket` output of the `OttoStack` stack. If you run Otto on your computer, skip this step and use `data/traces`.

```sh
aws s3 sync s3://<TracesBucket> traces --delete
```

**2.** Print the report.

```sh
mvn -q compile spring-boot:run \
  -Dspring-boot.run.main-class=otto.report.PromptReportCommand \
  -Dspring-boot.run.arguments=traces
```

It has one section for each version of each prompt. Chat has a prompt for short answers and one for "why" and "more", each with a variant for a question asked before a league is chosen. A section shows how often the first answer passed its checks, what the checks caught, how long the calls took, what an answer cost, and which chat tools failed.

Rates are shares of the first answers, one that could not be read included. They add up to less than all of them when a correction never came back.

Every rate has its counts beside it and the range the true rate could be in. Otto has few users, so the ranges are wide: 18 passes out of 20 could be anywhere from 70% to 97%. Two versions whose ranges overlap may be equally good.

**3.** Read the answers that went wrong. The report lists the trace ids of the chat answers you marked "Not helpful". A trace id starts the name of each of its files, so `find traces -name '<trace id>*'` finds what was said, if it is less than 30 days old.

The copy holds your chats. Delete it when you are done.
