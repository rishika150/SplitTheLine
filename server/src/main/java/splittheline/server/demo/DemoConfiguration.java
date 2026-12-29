package splittheline.server.demo;

import java.io.IOException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import splittheline.simulator.RunLimits;
import splittheline.simulator.Runs;

@Configuration
@Profile("demo")
@EnableScheduling
@EnableConfigurationProperties(DemoSettings.class)
class DemoConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(DemoConfiguration.class);
    private static final int ID_SHOWN = 8;

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    Runs runs(DemoSettings settings, Clock clock) throws IOException {
        RunLimits limits = new RunLimits(settings.runs(), settings.runsPerSession(),
                settings.creationsPerMinute(), settings.steps(), settings.idle(),
                settings.idleWhenFull());
        // A shortened ID is enough to follow a run in the log, and not enough to look for it.
        return new Runs(settings.storage(), limits, clock, (run, scanner, failure, cause) ->
                LOG.warn("run {} scanner {} {}", run.substring(0, Math.min(ID_SHOWN, run.length())),
                        scanner, failure, cause));
    }

    @Bean
    Sweeper sweeper(Runs runs) {
        return new Sweeper(runs);
    }

    static final class Sweeper {
        private final Runs runs;

        Sweeper(Runs runs) {
            this.runs = runs;
        }

        @Scheduled(fixedDelayString = "${demo.sweep}")
        void removeExpired() {
            int removed = runs.removeExpired();
            if (removed > 0) {
                LOG.info("removed {} idle runs, {} are left", removed, runs.count());
            }
        }
    }
}
