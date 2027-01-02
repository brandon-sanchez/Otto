package otto;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.util.ClassUtils;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentationTest {

    private static final Path SOURCES = Path.of("src", "main", "java", "otto");
    private static final Path README = Path.of("README.md");
    private static final Path ARCHITECTURE = Path.of("docs", "architecture.md");
    private static final Path RECORDS = Path.of("docs", "adr");

    private static final Pattern TOOL_COUNT = Pattern.compile("(?:from|its) (\\d+)\\s+tools");
    private static final Pattern LINK =
            Pattern.compile("(?m)(?:]\\(|^\\[[^]]+]:\\s*)(?![a-z]+:)([^)\\s]+)");
    private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6} (.+)$");
    private static final Pattern CODE_NAME = Pattern.compile("`([^`]+)`");

    @ParameterizedTest
    @ValueSource(strings = {"README.md", "docs/architecture.md"})
    void everyToolCountIsTheNumberOfChatTools(String document) throws IOException {
        assertThat(matches(TOOL_COUNT, Files.readString(Path.of(document))))
                .isNotEmpty()
                .containsOnly(String.valueOf(chatTools()));
    }

    @Test
    void theArchitectureGuideListsEveryPackage() throws IOException {
        String guide = Files.readString(ARCHITECTURE);
        String table = guide.substring(guide.indexOf("| Package |"));
        Set<String> listed = table.lines()
                .takeWhile(line -> line.startsWith("|"))
                .map(line -> line.split("\\|")[1])
                .flatMap(cell -> matches(CODE_NAME, cell).stream())
                .collect(Collectors.toSet());

        assertThat(listed).containsExactlyInAnyOrderElementsOf(packages());
    }

    @Test
    void theRecordIndexLinksEveryDecisionRecord() throws IOException {
        List<String> linked = matches(LINK, Files.readString(RECORDS.resolve("README.md")));
        try (Stream<Path> files = Files.list(RECORDS)) {
            assertThat(linked).containsAll(files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(".md") && !name.equals("README.md"))
                    .toList());
        }
    }

    @Test
    void everyLinkFindsItsFileAndHeading() throws IOException {
        try (Stream<Path> guides = Files.walk(Path.of("docs"))) {
            List<String> broken = Stream.concat(Stream.of(README), guides)
                    .filter(file -> file.toString().endsWith(".md"))
                    .flatMap(DocumentationTest::brokenLinks)
                    .toList();

            assertThat(broken).isEmpty();
        }
    }

    private static Stream<String> brokenLinks(Path document) {
        return matches(LINK, read(document)).stream()
                .filter(link -> !found(document.toAbsolutePath(), link))
                .map(link -> document + " links to " + link);
    }

    private static boolean found(Path document, String link) {
        String[] parts = link.split("#", 2);
        Path target = parts[0].isEmpty() ? document : document.resolveSibling(parts[0]);
        return Files.exists(target)
                && (parts.length == 1 || headingAnchors(target).contains(parts[1]));
    }

    private static List<String> headingAnchors(Path document) {
        return matches(HEADING, read(document)).stream()
                .map(heading -> heading.toLowerCase(Locale.ROOT)
                        .replaceAll("[^\\p{L}\\p{N}_ -]", "")
                        .replace(' ', '-'))
                .toList();
    }

    private static long chatTools() throws IOException {
        try (Stream<Path> files = Files.list(SOURCES.resolve("ask"))) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith("Tools.java"))
                    .map(name -> ClassUtils.resolveClassName(
                            "otto.ask." + name.replace(".java", ""), null))
                    .flatMap(tools -> Arrays.stream(tools.getDeclaredMethods()))
                    .map(method -> method.getAnnotation(Tool.class))
                    .filter(Objects::nonNull)
                    .count();
        }
    }

    private static List<String> packages() throws IOException {
        try (Stream<Path> folders = Files.list(SOURCES)) {
            return folders.filter(Files::isDirectory)
                    .map(folder -> folder.getFileName().toString())
                    .toList();
        }
    }

    private static List<String> matches(Pattern pattern, String text) {
        return pattern.matcher(text).results().map((MatchResult match) -> match.group(1)).toList();
    }

    private static String read(Path document) {
        try {
            return Files.readString(document);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + document, e);
        }
    }
}
