package otto.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import otto.traces.CallEnding;
import otto.traces.ModelCall;
import otto.traces.NoAnswer;
import otto.traces.PromptId;
import otto.traces.SavedTraces;
import otto.traces.ToolRun;
import otto.traces.Unhelpful;

/**
 * How each version of each prompt has done, worked out from saved
 * traces and written as plain text for a person to read.
 */
final class PromptReport {

    private static final Set<CallEnding> JUDGED =
            EnumSet.of(CallEnding.PASSED, CallEnding.SENT_BACK, CallEnding.REJECTED);

    private static final Set<CallEnding> ANSWERS =
            EnumSet.of(CallEnding.PASSED, CallEnding.ANSWERED, CallEnding.ANSWERED_BY_TOOL);

    private static final int MOST_COMMON = 5;

    private PromptReport() {
    }

    /** Returns the report, one section for each prompt version, oldest version first. */
    static String of(SavedTraces traces) {
        List<String> sections = new ArrayList<>();
        traces.calls().stream()
                .collect(Collectors.groupingBy(
                        call -> new PromptId(call.prompt(), call.promptVersion())))
                .entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<PromptId, List<ModelCall>> entry) ->
                                entry.getKey().name())
                        .thenComparing(entry -> firstDay(entry.getValue()))
                        .thenComparing(entry -> entry.getKey().version()))
                .forEach(entry -> sections.add(
                        section(entry.getKey(), entry.getValue(), traces.unhelpful())));
        if (sections.isEmpty()) {
            sections.add("No model calls are saved here.\n");
        }
        if (!traces.unreadable().isEmpty()) {
            sections.add("Left out %d files that hold no trace, such as %s.\n".formatted(
                    traces.unreadable().size(), traces.unreadable().getFirst()));
        }
        return String.join("\n", sections);
    }

    private static String section(PromptId prompt, List<ModelCall> calls,
            List<Unhelpful> marks) {
        List<String> lines = new ArrayList<>();
        lines.add("%s, version %s".formatted(prompt.name(), prompt.version()));
        lines.add("%s to %s, %d calls to %s".formatted(firstDay(calls), lastDay(calls),
                calls.size(), distinct(calls, ModelCall::requestModel)));
        lines.addAll(checks(calls));
        lines.addAll(speedAndCost(calls));
        lines.addAll(tools(calls));
        lines.addAll(notHelpful(calls, marks));
        return String.join("\n  ", lines) + "\n";
    }

    private static List<String> checks(List<ModelCall> calls) {
        long firstTries = count(calls, call -> call.attempt() == 1
                && (JUDGED.contains(call.ending()) || call.reason() == NoAnswer.UNREADABLE));
        List<String> lines = new ArrayList<>();
        if (firstTries > 0) {
            lines.add("Passed first time: " + new Share(count(calls, call ->
                    call.ending() == CallEnding.PASSED && call.attempt() == 1), firstTries)
                    .withRange());
            lines.add("Passed after a correction: " + new Share(count(calls, call ->
                    call.ending() == CallEnding.PASSED && call.attempt() > 1), firstTries)
                    .withRange());
            lines.add("Rejected: " + new Share(count(calls, call ->
                    call.ending() == CallEnding.REJECTED), firstTries).withRange());
        }
        List<String> failed = calls.stream()
                .flatMap(call -> call.failedChecks().stream()).toList();
        if (!failed.isEmpty()) {
            lines.add("Most failed checks: " + mostCommon(failed));
        }
        List<String> reasons = calls.stream()
                .filter(call -> call.ending() == CallEnding.NO_USABLE_ANSWER)
                .map(call -> call.provider() + " " + call.reason().code()).toList();
        if (!reasons.isEmpty()) {
            lines.add("Nothing usable came back: %s: %s".formatted(
                    new Share(reasons.size(), calls.size()).plain(), mostCommon(reasons)));
        }
        return lines;
    }

    private static List<String> speedAndCost(List<ModelCall> calls) {
        List<String> lines = new ArrayList<>();
        long[] times = calls.stream().mapToLong(ModelCall::durationMs).sorted().toArray();
        lines.add("Time for one call: median %s, slowest %s".formatted(
                seconds(times[(times.length - 1) / 2]), seconds(times[times.length - 1])));
        long answers = count(calls, call -> ANSWERS.contains(call.ending()));
        BigDecimal cost = calls.stream().map(ModelCall::costUsd).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long unpriced = count(calls, call -> call.costUsd() == null);
        lines.add("Cost: $%s in all%s%s".formatted(dollars(cost),
                answers == 0 ? "" : ", $%s for each of %d answers, retries included".formatted(
                        dollars(cost.divide(BigDecimal.valueOf(answers), 8,
                                RoundingMode.HALF_UP)), answers),
                unpriced == 0 ? "" : " (%d calls have no known cost)".formatted(unpriced)));
        List<ModelCall> counted = calls.stream()
                .filter(call -> call.usage().input() != null).toList();
        long input = counted.stream().mapToLong(call -> call.usage().input()).sum();
        long cached = counted.stream().map(call -> call.usage().cacheRead())
                .filter(Objects::nonNull).mapToLong(Long::longValue).sum();
        if (input > 0) {
            lines.add("Input tokens read from cache: " + new Share(cached, input).plain());
        }
        return lines;
    }

    private static List<String> tools(List<ModelCall> calls) {
        List<ToolRun> runs = calls.stream().flatMap(call -> call.tools().stream()).toList();
        if (runs.isEmpty()) {
            return List.of();
        }
        long questions = calls.stream().map(ModelCall::traceId).distinct().count();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "Tool calls: %.1f for each of %d questions",
                (double) runs.size() / questions, questions));
        lines.add("Tools that failed: " + troubled(runs, ToolRun.Result.FAILED));
        lines.add("Tools that said they can't answer: "
                + troubled(runs, ToolRun.Result.UNAVAILABLE));
        return lines;
    }

    private static String troubled(List<ToolRun> runs, ToolRun.Result result) {
        List<String> names = runs.stream().filter(run -> run.result() == result)
                .map(ToolRun::name).toList();
        String share = new Share(names.size(), runs.size()).plain();
        return names.isEmpty() ? share : share + ": " + mostCommon(names);
    }

    private static List<String> notHelpful(List<ModelCall> calls, List<Unhelpful> marks) {
        Set<String> answered = calls.stream()
                .filter(call -> call.ending() == CallEnding.ANSWERED
                        || call.ending() == CallEnding.ANSWERED_BY_TOOL)
                .map(ModelCall::traceId).collect(Collectors.toSet());
        Set<MarkedAnswer> marked = marks.stream()
                .filter(mark -> answered.contains(mark.traceId()))
                .map(mark -> new MarkedAnswer(mark.traceId(), mark.leagueId()))
                .collect(Collectors.toSet());
        return marked.isEmpty() ? List.of() : List.of("Marked not helpful: %d (traces %s)"
                .formatted(marked.size(), marked.stream().map(MarkedAnswer::traceId).distinct()
                        .sorted().collect(Collectors.joining(", "))));
    }

    private record MarkedAnswer(String traceId, String leagueId) {
    }

    private static String mostCommon(List<String> names) {
        return names.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(MOST_COMMON)
                .map(entry -> entry.getKey() + " " + entry.getValue())
                .collect(Collectors.joining(", "));
    }

    private static String distinct(List<ModelCall> calls, Function<ModelCall, String> field) {
        return calls.stream().map(field).distinct().sorted().collect(Collectors.joining(", "));
    }

    private static long count(List<ModelCall> calls, Predicate<ModelCall> which) {
        return calls.stream().filter(which).count();
    }

    private static LocalDate firstDay(List<ModelCall> calls) {
        return calls.stream().map(PromptReport::day).min(Comparator.naturalOrder()).orElseThrow();
    }

    private static LocalDate lastDay(List<ModelCall> calls) {
        return calls.stream().map(PromptReport::day).max(Comparator.naturalOrder()).orElseThrow();
    }

    private static LocalDate day(ModelCall call) {
        return LocalDate.ofInstant(call.startedAt(), ZoneOffset.UTC);
    }

    private static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.1f s", millis / 1000.0);
    }

    private static String dollars(BigDecimal amount) {
        return amount.setScale(5, RoundingMode.HALF_UP).toPlainString();
    }
}
