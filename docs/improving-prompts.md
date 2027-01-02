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

The three check rates, passed first time, passed after a correction and rejected, are shares of the first answers, one that could not be read included. They add up to less than all of them when a correction never came back.

Each of those three has its counts beside it and the range the true rate could be in. The other rates show their counts only. Otto has few users, so the ranges are wide: 18 passes out of 20 could be anywhere from 70% to 97%. Two versions whose ranges overlap may be equally good.

**3.** Read the answers that went wrong. The report lists the trace ids of the chat answers you marked "Not helpful". A trace id starts the name of each of its files, so `find traces -name '<trace id>*'` finds what was said, if it is less than 30 days old.

## Try a new prompt on saved answers

The replay command sends saved evidence to the model again, once under the prompt it was saved with and once under the prompt in the code now. The same code checks judge both. It costs money, so it runs only when you ask for it.

**1.** Put the answers to try in one folder.

- Checked advice is in its Decision Record. Copy it from the `DecisionRecordsBucket` output of the stack, under `records/`, or from `data/decision-records/records` on your computer. A call's trace names its record in `otto.decision_record.run_id`.
- A chat answer is a file under `chat-text/` in the traces.

**2.** Change the prompt in the code.

**3.** Replay the folder.

```sh
OPENAI_API_KEY=... mvn test -Preal-model -Dtest=RealModelReplayTest \
  -Dotto.replay.cases=<folder> \
  -Dotto.replay.models=gpt-5.6-luna:none,gpt-5.6-luna:low
```

**4.** Open `target/prompt-replay.html` and judge the answers side by side.

- `otto.replay.models` compares OpenAI models and reasoning levels. Leave it out to use the ones Otto runs with. Claude and Gemini can't be replayed.
- It stops before the first call if it would make more than 20. Raise that with `-Dotto.replay.max-calls`.
- If the prompt hasn't changed, each case is asked once for each model setting.
- Each answer is a first try, with no correction, so you see what the prompt does on its own.
- A chat answer is replayed from the tool results it had. That shows how the prompt words an answer, not which tools it picks. No code check judges chat. When a tool's checked answer was the reply, no model wrote it, so the case is left out: replay that tool's Decision Record.
- A waiver board can be replayed only if its record has `boardRules` in its `comparisons`.

Change one thing at a time, replay the same 20 to 50 cases, and keep the change only if the answers are better.

The copies hold your chats. Delete them when you are done.
