package splittheline.organizer.local;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.SpringApplication;
import splittheline.organizer.server.OrganizerApplication;

/**
 * The organizer with a PostgreSQL that is started and stopped with it. Only for one computer: this
 * PostgreSQL has no password, and can be reached by every program that runs here.
 */
public final class LocalOrganizer {
    private LocalOrganizer() {}

    public static void main(String[] arguments) throws Exception {
        Path directory = Path.of(System.getProperty("organizer.local", "build/organizer"))
                .toAbsolutePath();
        Files.createDirectories(directory);
        EmbeddedPostgres postgres = EmbeddedPostgres.builder()
                .setDataDirectory(directory.resolve("postgres"))
                .setCleanDataDirectory(false)
                .setServerConfig("shared_buffers", "32MB")
                .setServerConfig("max_connections", "20")
                .start();
        List<String> all = new ArrayList<>(List.of(arguments));
        all.add("--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"));
        all.add("--spring.datasource.hikari.maximum-pool-size=6");
        all.add("--organizer.directory=" + directory.resolve("keys"));
        SpringApplication application = new SpringApplication(OrganizerApplication.class);
        // After Spring has finished with the database, and not at the same time.
        application.setRegisterShutdownHook(false);
        var context = application.run(all.toArray(String[]::new));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            context.close();
            try {
                postgres.close();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }));
    }
}
