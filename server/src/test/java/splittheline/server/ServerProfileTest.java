package splittheline.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import splittheline.simulator.Run.Mode;
import splittheline.simulator.Runs;

/** What starting and stopping the server does. */
class ServerProfileTest {
    @TempDir Path storage;

    @Test
    void withoutTheDemoProfileThereIsNoSimulator() {
        try (ConfigurableApplicationContext server = start()) {
            assertFalse(server.containsBean("runs"));
            assertFalse(server.containsBean("demoController"));
        }
    }

    /** A deployment that says nothing about limits or the demonstration must not get either. */
    @Test
    void anotherProfileDoesNotBringTheDemoWithIt() {
        try (ConfigurableApplicationContext server = start("--spring.profiles.active=production")) {
            assertFalse(server.containsBean("runs"));
            assertFalse(server.getEnvironment().containsProperty("demo.runs"));
        }
    }

    @Test
    void stoppingTheServerLeavesNoDatabases() throws Exception {
        try (ConfigurableApplicationContext server =
                start("--spring.profiles.active=demo", "--demo.storage=" + storage)) {
            server.getBean(Runs.class).create("me", Mode.SANDBOX, null);
            assertEquals(1, runs());
        }
        assertEquals(0, runs());
    }

    @Test
    void twoServersDoNotShareStorage() {
        String[] arguments = {"--spring.profiles.active=demo", "--demo.storage=" + storage};
        try (ConfigurableApplicationContext server = start(arguments)) {
            assertTrue(server.isRunning());
            assertThrows(Exception.class, () -> start(arguments).close());
        }
    }

    private static ConfigurableApplicationContext start(String... arguments) {
        List<String> all = Stream.concat(
                Stream.of("--server.port=0"), Stream.of(arguments)).toList();
        return SpringApplication.run(ServerApplication.class, all.toArray(String[]::new));
    }

    private long runs() throws Exception {
        try (Stream<Path> children = Files.list(storage)) {
            return children.filter(Files::isDirectory).count();
        }
    }
}
