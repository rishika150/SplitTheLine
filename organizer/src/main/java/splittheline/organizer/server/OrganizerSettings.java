package splittheline.organizer.server;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * @param directory for the key that encrypts the events' signing keys, and for the setup code
 * @param largestEvent most tickets of one event
 * @param largestBody longest request that is read
 * @param challengeLifetime how long a phone may take to answer a challenge
 * @param pairingLifetime how long a pairing code can be used
 */
@ConfigurationProperties("organizer")
public record OrganizerSettings(
        Path directory, int largestEvent, DataSize largestBody, Duration challengeLifetime,
        Duration pairingLifetime) {
    public OrganizerSettings {
        if (directory == null || directory.toString().isBlank()) {
            throw new IllegalArgumentException(
                    "organizer.directory has to say where the organizer's key is kept");
        }
    }
}
