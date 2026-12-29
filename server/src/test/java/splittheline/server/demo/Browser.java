package splittheline.server.demo;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A client with cookies of its own, talking to the real server over a real connection. */
final class Browser {
    static final JsonMapper JSON = new JsonMapper();

    private final String base;
    private final HttpClient client = HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
            .connectTimeout(Duration.ofSeconds(5)).build();
    private int commands;

    Browser(int port) {
        this.base = "http://127.0.0.1:" + port + DemoController.PATH;
    }

    record Answer(int status, String body, HttpResponse<String> response) {
        JsonNode json() {
            return JSON.readTree(body);
        }

        String code() {
            return json().path("code").asString();
        }
    }

    Answer get(String path) throws Exception {
        return send(request(path).GET());
    }

    /** Outside of the runs, whose address the other methods begin with. */
    Answer at(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base).resolve(path)).GET());
    }

    Answer post(String path, String body) throws Exception {
        return send(request(path).header("Content-Type", "application/json")
                .POST(body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body)));
    }

    Answer delete(String path) throws Exception {
        return send(request(path).DELETE());
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20));
    }

    Answer send(HttpRequest.Builder request) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(request.build(), BodyHandlers.ofString());
        return new Answer(response.statusCode(), response.body(), response);
    }

    static BodyPublisher unmeasured(String body) {
        return BodyPublishers.fromPublisher(BodyPublishers.ofString(body));
    }

    /** Creates a run and returns its path. */
    String create(String mode) throws Exception {
        Answer created = post("", "{\"mode\":\"" + mode + "\"}");
        if (created.status() != 201) {
            throw new AssertionError(created.body());
        }
        return "/" + created.json().path("id").asString();
    }

    int step(String run) throws Exception {
        return get(run).json().path("step").asInt();
    }

    Answer advance(String run) throws Exception {
        return post(run + "/guide/advance", "{\"commandId\":\"command-" + ++commands
                + "\",\"expectedStep\":" + step(run) + "}");
    }

    Answer command(String run, String action) throws Exception {
        return command(run, "command-" + ++commands, step(run), action);
    }

    Answer command(String run, String id, int step, String action) throws Exception {
        return post(run + "/commands", "{\"commandId\":\"" + id + "\",\"expectedStep\":" + step
                + ",\"action\":" + action + "}");
    }

    static String scan(String scanner, long ticket) {
        return "{\"type\":\"SCAN\",\"scanner\":\"" + scanner + "\",\"ticket\":" + ticket + "}";
    }

    static String on(String type, String scanner) {
        return "{\"type\":\"" + type + "\",\"scanner\":\"" + scanner + "\"}";
    }
}
