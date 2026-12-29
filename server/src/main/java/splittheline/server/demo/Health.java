package splittheline.server.demo;

import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import splittheline.simulator.Runs;

/** For whatever watches this service. Without its storage it can answer, and cannot run anything. */
@RestController
@Profile("demo")
class Health {
    private final Runs runs;

    Health(Runs runs) {
        this.runs = runs;
    }

    @GetMapping("/health")
    ResponseEntity<Map<String, String>> health() {
        return runs.isWorking()
                ? ResponseEntity.ok(Map.of("status", "UP"))
                : ResponseEntity.status(503).body(Map.of("status", "DOWN"));
    }
}
