package splittheline.server.demo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import splittheline.simulator.Runs;

/** The real server on a port of its own. Only the time is under the control of the tests. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
abstract class DemoServerTest {
    @TempDir static Path storage;

    @LocalServerPort int port;
    @Autowired TestClock clock;
    @Autowired Runs runs;
    @Autowired DemoSettings settings;

    Browser browser;

    @TestConfiguration
    static class Time {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("demo.storage", () -> storage.resolve("runs").toString());
        // Tests clear away idle runs themselves.
        registry.add("demo.sweep", () -> "1h");
    }

    @BeforeEach
    void openBrowser() {
        browser = new Browser(port);
    }

    @AfterEach
    void clearAway() {
        clock.advance(Duration.ofHours(1));
        runs.removeExpired();
    }

    static List<Path> directories() throws IOException {
        try (Stream<Path> children = Files.list(storage.resolve("runs"))) {
            return children.filter(Files::isDirectory).toList();
        }
    }
}
