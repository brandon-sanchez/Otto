package otto.report;

import java.io.IOException;
import java.nio.file.Path;

import otto.traces.SavedTraces;

/**
 * Prints how each version of each prompt has done. It takes one
 * argument, the folder the traces are in.
 */
public final class PromptReportCommand {

    private PromptReportCommand() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Give one folder of traces");
        }
        System.out.print(PromptReport.of(SavedTraces.in(Path.of(args[0]))));
    }
}
