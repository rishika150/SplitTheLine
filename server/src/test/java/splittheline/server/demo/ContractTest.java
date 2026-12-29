package splittheline.server.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static splittheline.server.demo.Browser.on;
import static splittheline.server.demo.Browser.scan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Collects every field that real responses contain, with its types, and compares the result with
 * {@code contract.txt}. A client is written against that file, so a difference is a decision and
 * never an accident. The new version is written to {@code build/contract.txt}.
 */
class ContractTest extends DemoServerTest {
    private final Map<String, TreeSet<String>> fields = new TreeMap<>();

    @Test
    void responsesHaveTheAgreedFields() throws Exception {
        String story = browser.create("GUIDED");
        look(story);
        for (int milestone = 1; milestone <= 9; milestone++) {
            collect("command", browser.advance(story).json());
            look(story);
        }
        collect("replay", browser.post(story + "/replay", null).json());

        String sandbox = browser.create("SANDBOX");
        for (String action : new String[] {
            "{\"type\":\"REQUEST_TRANSFER\",\"scanner\":\"E\",\"group\":\"Blue 02\",\"from\":\"A\"}",
            "{\"type\":\"DELIVER\",\"message\":\"m1\"}",
            "{\"type\":\"COMMIT_TRANSFER\",\"scanner\":\"A\",\"message\":\"m1\"}",
            "{\"type\":\"DELAY\",\"message\":\"m2\",\"actions\":2}",
            scan("B", 251), on("POWER_OFF", "B"), on("LOSE", "C"),
            "{\"type\":\"DELIVER\",\"message\":\"m2\",\"to\":\"F\"}", on("CLOSE", "D"),
            on("UPLOAD", "D"),
            "{\"type\":\"SHOW_FORGED\",\"scanner\":\"A\",\"forgery\":\"TICKET_HOMEMADE\",\"ticket\":146}",
            "{\"type\":\"SHOW_FORGED\",\"scanner\":\"E\",\"forgery\":\"GRANT_CHANGED_TICKETS\","
                    + "\"group\":\"Blue 02\"}"
        }) {
            collect("command", browser.command(sandbox, action).json());
            look(sandbox);
        }
        collect("run", browser.post("", "{\"mode\":\"SANDBOX\",\"from\":{\"run\":\"" + story.substring(1)
                + "\",\"step\":3}}").json());
        collect("runs", browser.get("").json());
        collect("error", browser.command(sandbox, on("POWER_ON", "C")).json());
        collect("error", browser.command(sandbox, scan("A", 0)).json());

        String actual = fields.entrySet().stream()
                .map(field -> field.getKey() + ": " + String.join(" | ", field.getValue()))
                .collect(Collectors.joining("\n", "", "\n"));
        Files.writeString(Path.of("build", "contract.txt"), actual);
        String agreed;
        try (var in = getClass().getResourceAsStream("/contract.txt")) {
            agreed = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(agreed, actual);
    }

    private void look(String run) throws Exception {
        collect("run", browser.get(run).json());
        collect("observer", browser.get(run + "/views/observer").json());
        collect("server", browser.get(run + "/views/server").json());
        for (String scanner : new String[] {"A", "B", "E", "F"}) {
            collect("scanner", browser.get(run + "/views/" + scanner).json());
        }
        collect("trace", browser.get(run + "/trace").json());
        collect("localTrace", browser.get(run + "/trace?perspective=A").json());
        collect("localTrace", browser.get(run + "/trace?perspective=server").json());
        for (String perspective : new String[] {"observer", "A", "E", "server"}) {
            collect("records",
                    browser.get(run + "/records?perspective=" + perspective).json());
        }
        collect("steps", browser.get(run + "/steps").json());
        collect("actions", browser.get(run + "/actions").json());
    }

    private void collect(String path, JsonNode node) {
        TreeSet<String> types = fields.computeIfAbsent(path, key -> new TreeSet<>());
        if (node.isObject()) {
            types.add("object");
            node.properties().forEach(
                    field -> collect(path + "." + field.getKey(), field.getValue()));
        } else if (node.isArray()) {
            types.add("array");
            node.forEach(element -> collect(path + "[]", element));
        } else {
            types.add(node.isNull() ? "null" : node.isIntegralNumber() ? "integer"
                    : node.isBoolean() ? "boolean" : "string");
        }
    }
}
