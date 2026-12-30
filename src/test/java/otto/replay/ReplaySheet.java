package otto.replay;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.util.HtmlUtils;

import otto.storage.OttoJson;

/** Writes replayed answers as a page with the answers to each case side by side. */
final class ReplaySheet {

    private static final String STYLE = """
            body { font: 16px/1.5 system-ui, sans-serif; margin: 2rem; }
            section { margin-bottom: 3rem; }
            .answers { display: flex; gap: 2rem; align-items: flex-start; overflow-x: auto; }
            .answer { flex: 1 1 22rem; min-width: 22rem; }
            .text { white-space: pre-wrap; overflow-wrap: anywhere; }
            """;

    private ReplaySheet() {
    }

    static String of(List<PromptReplay.Compared> compared, List<String> leftOut) {
        StringBuilder page = new StringBuilder("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                + "<meta charset=\"utf-8\">\n<title>Replayed answers</title>\n<style>\n" + STYLE
                + "</style>\n</head>\n<body>\n<h1>Replayed answers</h1>\n");
        for (PromptReplay.Compared one : compared) {
            page.append("<section>\n<h2>").append(escape(one.replayed().asked()))
                    .append("</h2>\n<p>").append(escape(one.replayed().name()))
                    .append("</p>\n<div class=\"answers\">\n");
            one.answers().forEach(answer -> page.append(
                    column(answer, one.replayed().checks().isPresent())));
            page.append("</div>\n</section>\n");
        }
        if (!leftOut.isEmpty()) {
            page.append("<h2>Left out</h2>\n<ul>\n");
            leftOut.forEach(reason -> page.append("<li>").append(escape(reason))
                    .append("</li>\n"));
            page.append("</ul>\n");
        }
        return page.append("</body>\n</html>\n").toString();
    }

    private static String column(PromptReplay.Answer answer, boolean checked) {
        StringBuilder column = new StringBuilder("<div class=\"answer\">\n<h3>")
                .append(switch (answer.prompt()) {
                    case SAVED -> "Saved prompt";
                    case CURRENT -> "Current prompt";
                    case UNCHANGED -> "Prompt (unchanged)";
                })
                .append("</h3>\n<p>")
                .append(escape("%s, reasoning %s".formatted(answer.setting().model(),
                        answer.setting().reasoningLevel())))
                .append("<br>")
                .append(String.format(Locale.ROOT, "%.1f s, %d tokens in, %d out",
                        answer.millis() / 1000.0, answer.inputTokens(), answer.outputTokens()))
                .append("</p>\n");
        if (!answer.failures().isEmpty()) {
            column.append("<p><strong>Failed</strong></p>\n<ul>\n");
            answer.failures().forEach(failure -> column.append("<li>").append(escape(failure))
                    .append("</li>\n"));
            column.append("</ul>\n");
        } else {
            column.append(checked ? "<p>Passed every check</p>\n"
                    : "<p>No code check judges this answer</p>\n");
        }
        return column.append(text(answer.reply())).append("</div>\n").toString();
    }

    /** Shows the message a user would read first, with the whole reply folded under it. */
    private static String text(String reply) {
        String whole = "<div class=\"text\">" + escape(reply) + "</div>\n";
        try {
            JsonNode message = OttoJson.MAPPER.readTree(reply).path("message");
            return message.isTextual() ? "<div class=\"text\">" + escape(message.asText())
                    + "</div>\n<details><summary>Whole reply</summary>" + whole + "</details>\n"
                    : whole;
        } catch (IOException e) {
            return whole;
        }
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }
}
