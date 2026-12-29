package splittheline.organizer.server;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/** The organizer's own service. It is a program apart from the public simulator, and shares no data with it. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class OrganizerApplication {
    public static void main(String[] arguments) {
        SpringApplication.run(OrganizerApplication.class, arguments);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
