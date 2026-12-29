package splittheline.server.demo;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * @param storage directory for the databases of running simulations. Nothing else may use it.
 * @param largestRequest longest body that is read
 * @param sweep how often idle runs are looked for
 */
@ConfigurationProperties("demo")
public record DemoSettings(
        Path storage, int runs, int runsPerSession, int creationsPerMinute, int steps,
        Duration idle, Duration idleWhenFull, DataSize largestRequest, Duration sweep) {}
