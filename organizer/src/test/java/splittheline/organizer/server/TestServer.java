package splittheline.organizer.server;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The real service on a real PostgreSQL, over real connections. Shared by all tests of this JVM. */
final class TestServer {
    static final String NAME = "Test organizer";
    /** Made up for these tests. The account exists only in their database. */
    static final String PASSWORD = "only for these tests";

    private static TestServer shared;

    final EmbeddedPostgres postgres;
    final Path directory;
    ConfigurableApplicationContext context;
    int port;

    private TestServer() throws IOException {
        directory = Files.createTempDirectory("organizer-test");
        postgres = EmbeddedPostgres.builder()
                .setServerConfig("shared_buffers", "32MB").start();
        start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            context.close();
            try {
                postgres.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }));
    }

    static synchronized TestServer get() {
        if (shared == null) {
            try {
                shared = new TestServer();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return shared;
    }

    void start() {
        context = new SpringApplicationBuilder(OrganizerApplication.class).registerShutdownHook(false)
                .run("--server.port=0", "--organizer.directory=" + directory,
                        "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"),
                        "--spring.datasource.hikari.maximum-pool-size=8", "--logging.level.root=warn");
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    /** As after a crash of the program: only the database and the key file are left. */
    void restart() {
        context.close();
        start();
    }

    <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    JdbcClient sql() {
        return bean(JdbcClient.class);
    }

    /** A browser in which somebody is signed in. */
    Browser signedIn() throws Exception {
        if (!bean(Organizers.class).isSetUp()) {
            bean(Organizers.class).add(NAME, PASSWORD);
        }
        Browser browser = new Browser(port);
        browser.signIn(NAME, PASSWORD);
        return browser;
    }
}
