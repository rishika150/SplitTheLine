package splittheline.organizer.server;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** For whatever watches this service. It says whether the service can work, and nothing about why not. */
@RestController
class Health {
    static final String PATH = "/health";

    private final JdbcClient sql;

    Health(JdbcClient sql) {
        this.sql = sql;
    }

    @GetMapping(PATH)
    ResponseEntity<Map<String, String>> health() {
        try {
            sql.sql("SELECT 1").query(Integer.class).single();
            return ResponseEntity.ok(Map.of("status", "UP"));
        } catch (RuntimeException e) {
            return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
        }
    }
}
