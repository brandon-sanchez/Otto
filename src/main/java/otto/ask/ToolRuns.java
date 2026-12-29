package otto.ask;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import otto.advice.ToolAnswer;
import otto.traces.ToolRun;

/**
 * Times the chat tools of one round for the trace, by name and never by
 * what they were asked or answered. Safe to read while a tool is
 * still running on another thread.
 */
final class ToolRuns {

    private final List<ToolRun> finished = new ArrayList<>();

    /** The tool running now, or null between tools. */
    private String running;

    private long startedNanos;

    /** Returns the same tools, each noted here as it runs. */
    List<ToolCallback> timing(List<ToolCallback> tools) {
        return tools.stream().<ToolCallback>map(Timed::new).toList();
    }

    /** Returns the runs so far. A tool still running counts as failed. */
    synchronized List<ToolRun> ended() {
        finish(ToolRun.Result.FAILED);
        return List.copyOf(finished);
    }

    private synchronized void start(String tool) {
        running = tool;
        startedNanos = System.nanoTime();
    }

    private synchronized void finish(ToolRun.Result result) {
        if (running == null) {
            return;
        }
        finished.add(new ToolRun(running, (System.nanoTime() - startedNanos) / 1_000_000, result));
        running = null;
    }

    private final class Timed implements ToolCallback {

        private final ToolCallback tool;

        private Timed(ToolCallback tool) {
            this.tool = tool;
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return tool.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return tool.getToolMetadata();
        }

        @Override
        public String call(String input) {
            return call(input, null);
        }

        @Override
        public String call(String input, ToolContext context) {
            start(getToolDefinition().name());
            ToolRun.Result result = ToolRun.Result.FAILED;
            try {
                String answer = tool.call(input, context);
                result = ToolAnswer.isUnavailable(answer)
                        ? ToolRun.Result.UNAVAILABLE : ToolRun.Result.OK;
                return answer;
            } finally {
                finish(result);
            }
        }
    }
}
