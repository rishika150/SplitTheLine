package splittheline.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Serves nothing by itself. The {@code demo} profile adds the public simulator. */
@SpringBootApplication
public class ServerApplication {
    public static void main(String[] arguments) {
        SpringApplication.run(ServerApplication.class, arguments);
    }
}
