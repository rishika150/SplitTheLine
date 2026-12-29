package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** A new installation with a database of its own. */
class SetupTest {
    @TempDir Path directory;

    @Test
    void whoeverCanReadTheServersFilesMakesTheFirstAccount() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.builder()
                .setServerConfig("shared_buffers", "16MB").start()) {
            String url = "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres");
            Path file = directory.resolve(Organizers.SETUP_FILE);
            try (ConfigurableApplicationContext server = start(url)) {
                Browser browser = new Browser(Integer.parseInt(
                        server.getEnvironment().getProperty("local.server.port")));
                assertFalse(browser.get("/v1/session").json().path("setUp").asBoolean());
                String code = Files.readString(file);

                assertEquals("WRONG_CREDENTIALS", setUp(browser, "AAAA-BBBB-CCCC-DDDD", "long enough 12"));
                assertEquals("INVALID_REQUEST", setUp(browser, code, "short"));
                assertEquals("", setUp(browser, code, "long enough 12"));
                assertTrue(browser.get("/v1/session").json().path("setUp").asBoolean());
                assertFalse(Files.exists(file));
                assertEquals("ALREADY_SET_UP", setUp(browser, code, "long enough 12"));
                assertEquals(204, browser.signIn("First", "long enough 12").status());
                assertEquals(201, browser.post("/v1/events", Fair.plan("First event")).status());
            }

            // Without a sealed event a new key can be made. With one, the lost key must not be replaced.
            Files.delete(directory.resolve(IssuerKeys.FILE));
            start(url).close();
            try (var sql = postgres.getPostgresDatabase().getConnection();
                    var statement = sql.createStatement()) {
                statement.executeUpdate("UPDATE event SET phase = 'SEALED', manifest = '\\x00',"
                        + " start_record = '\\x00', issuer_key = '\\x00'");
            }
            Files.delete(directory.resolve(IssuerKeys.FILE));
            assertThrows(Exception.class, () -> start(url).close());
            assertFalse(Files.exists(directory.resolve(IssuerKeys.FILE)));
        }
    }

    /** It has to say so when the database is gone, and may not say why. */
    @Test
    void healthDependsOnTheDatabase() throws Exception {
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
        try (var running = start("--spring.datasource.url="
                + postgres.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.hikari.connection-timeout=500")) {
            Browser browser = new Browser(
                    running.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
            assertEquals(200, browser.get("/health").status());
            postgres.close();
            Browser.Answer down = browser.get("/health");
            assertEquals(503, down.status());
            assertEquals("DOWN", down.json().path("status").asString());
            assertEquals(1, down.json().size());
        }
    }

    private static String setUp(Browser browser, String code, String password) throws Exception {
        Browser.Answer answer = browser.post(
                "/v1/setup", Map.of("code", code, "name", "First", "password", password));
        return answer.status() == 204 ? "" : answer.code();
    }

    private ConfigurableApplicationContext start(String... database) {
        List<String> all = new ArrayList<>(List.of(database));
        all.addAll(List.of("--server.port=0", "--organizer.directory=" + directory,
                "--spring.datasource.hikari.maximum-pool-size=3", "--logging.level.root=off"));
        return new SpringApplicationBuilder(OrganizerApplication.class).registerShutdownHook(false)
                .run(all.toArray(String[]::new));
    }
}
