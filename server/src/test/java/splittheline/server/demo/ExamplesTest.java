package splittheline.server.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static splittheline.server.demo.Browser.on;
import static splittheline.server.demo.Browser.scan;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import splittheline.server.demo.Browser.Answer;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the running server for every example in {@code docs/examples} and compares. Only the run's ID,
 * the digests and the sizes of signed messages are replaced, because they are different every time.
 * New versions are written to {@code build/examples}.
 */
class ExamplesTest extends DemoServerTest {
    private static final Path DOCUMENTED = Path.of("..", "docs", "examples");
    private static final Path ACTUAL = Path.of("build", "examples");
    private static final JsonMapper PRETTY =
            JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private final List<String> different = new ArrayList<>();

    @Test
    void theDocumentedExamplesAreReal() throws Exception {
        Files.createDirectories(ACTUAL);
        Answer created = browser.post("", "{\"mode\":\"GUIDED\"}");
        String story = "/" + created.json().path("id").asString();
        example("create-guided-run", "POST", "", "{\"mode\":\"GUIDED\"}", created, story);
        advance(story, 1, 0);
        example("advance-to-first-scan", "POST", "/guide/advance", command(2, 3, null),
                advance(story, 2, 3), story);
        advance(story, 3, 6);
        show("steps-in-transit", story, "/steps");
        advance(story, 4, 8);
        advance(story, 5, 9);
        show("lost-receipt-observer", story, "/views/observer");
        show("lost-receipt-scanner-A", story, "/views/A");
        show("lost-receipt-scanner-E", story, "/views/E");
        show("lost-receipt-server", story, "/views/server");
        show("lost-receipt-trace-of-A", story, "/trace?perspective=A");
        for (int[] milestone : new int[][] {{6, 10}, {7, 11}, {8, 16}, {9, 17}}) {
            advance(story, milestone[0], milestone[1]);
        }
        show("completed-observer", story, "/views/observer");
        example("replay", "POST", "/replay", null, browser.post(story + "/replay", null), story);

        String sandbox = browser.create("SANDBOX");
        for (Object[] step : new Object[][] {
            {"refused-scan", 1, 1, scan("E", 145)}, {"stale-command", 2, 1, scan("A", 145)},
            {"command-id-conflict", 1, 1, scan("A", 145)},
            {"impossible-action", 3, 2, on("POWER_ON", "A")}
        }) {
            String body = command((int) step[1], (int) step[2], (String) step[3]);
            example((String) step[0], "POST", "/commands", body,
                    browser.post(sandbox + "/commands", body), sandbox);
        }
        show("actions", sandbox, "/actions");

        String from = "{\"mode\":\"SANDBOX\",\"from\":{\"run\":\"" + story.substring(1)
                + "\",\"step\":8},\"commandId\":\"example-copy\"}";
        Answer copied = browser.post("", from);
        String copy = "/" + copied.json().path("id").asString();
        example("copy-in-transit", "POST", "", from.replace(story.substring(1), "STORY"), copied, copy);
        String lose = command(1, 8, on("LOSE", "E"));
        example("lose-the-recipient", "POST", "/commands", lose,
                browser.post(copy + "/commands", lose), copy);
        show("stopped-for-good-observer", copy, "/views/observer");

        assertEquals(List.of(), different, "compare build/examples with docs/examples");
        try (var documented = Files.list(DOCUMENTED); var actual = Files.list(ACTUAL)) {
            assertEquals(actual.map(Path::getFileName).sorted().toList(),
                    documented.map(Path::getFileName).sorted().toList());
        }
    }

    private Answer advance(String run, int milestone, int step) throws Exception {
        Answer answer = browser.post(run + "/guide/advance", command(milestone, step, null));
        assertEquals(200, answer.status(), answer.body());
        return answer;
    }

    private static String command(int number, int step, String action) {
        return "{\"commandId\":\"example-" + number + "\",\"expectedStep\":" + step
                + (action == null ? "" : ",\"action\":" + action) + "}";
    }

    private void show(String name, String run, String path) throws Exception {
        example(name, "GET", path, null, browser.get(run + path), run);
    }

    private void example(
            String name, String method, String path, String body, Answer answer, String run)
            throws Exception {
        String shown = path.isEmpty() ? "" : "/RUN" + path;
        Map<String, Object> example = new LinkedHashMap<>();
        example.put("request", method + " " + DemoController.PATH + shown);
        example.put("body", body == null ? null : Browser.JSON.readTree(body));
        example.put("status", answer.status());
        example.put("response", answer.json());
        String text = PRETTY.writeValueAsString(example)
                .replace(run.substring(1), "RUN")
                .replaceAll("\"run\" : \"[0-9a-f-]{36}\"", "\"run\" : \"STORY\"")
                .replaceAll("\"[0-9a-f]{64}\"", "\"DIGEST\"")
                .replaceAll("\"size\" : \\d+", "\"size\" : 180")
                .replace(System.lineSeparator(), "\n") + "\n";
        Files.writeString(ACTUAL.resolve(name + ".json"), text);
        Path documented = DOCUMENTED.resolve(name + ".json");
        if (!Files.exists(documented) || !Files.readString(documented).equals(text)) {
            different.add(name);
        }
    }
}
