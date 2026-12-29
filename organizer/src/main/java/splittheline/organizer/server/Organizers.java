package splittheline.organizer.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import splittheline.organizer.server.Refusal.Code;

/** The people who may sign in. Each of them sees only events of their own. */
@Component
class Organizers implements UserDetailsService {
    static final String SETUP_FILE = "setup-code.txt";

    private static final Logger LOG = LoggerFactory.getLogger(Organizers.class);
    private static final int SHORTEST_PASSWORD = 12;
    /** More would be cut off without a word by the function that hashes it. */
    private static final int LONGEST_PASSWORD_BYTES = 72;
    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_SIZE = 16;

    private final JdbcClient sql;
    private final PasswordEncoder passwords;
    private final Path setupFile;

    Organizers(JdbcClient sql, PasswordEncoder passwords, OrganizerSettings settings) {
        this.sql = sql;
        this.passwords = passwords;
        this.setupFile = settings.directory().resolve(SETUP_FILE);
    }

    /** Whoever is signed in. */
    record Organizer(long id, String name, String password) implements UserDetails {
        private static final long serialVersionUID = 1L;

        @Override
        public List<GrantedAuthority> getAuthorities() {
            return List.of();
        }

        @Override
        public String getPassword() {
            return password;
        }

        @Override
        public String getUsername() {
            return name;
        }

        @Override
        public String toString() {
            return "organizer " + id;
        }
    }

    @Override
    public Organizer loadUserByUsername(String name) {
        return sql.sql("SELECT id, name, password FROM organizer WHERE name = :name")
                .param("name", name)
                .query((row, n) -> new Organizer(row.getLong(1), row.getString(2), row.getString(3)))
                .optional().orElseThrow(() -> new UsernameNotFoundException("unknown"));
    }

    boolean isSetUp() {
        return sql.sql("SELECT EXISTS (SELECT 1 FROM organizer)").query(Boolean.class).single();
    }

    /**
     * Without this, whoever opened a fresh installation first would own it. The code is in a file that
     * only the server's own user can read, and never in the log.
     */
    @EventListener(ApplicationReadyEvent.class)
    void prepareSetup() throws IOException {
        if (isSetUp()) {
            Files.deleteIfExists(setupFile);
            return;
        }
        if (Files.notExists(setupFile)) {
            SecureRandom random = new SecureRandom();
            StringBuilder code = new StringBuilder();
            for (int i = 0; i < CODE_SIZE; i++) {
                code.append(i > 0 && i % 4 == 0 ? "-" : "")
                        .append(CODE_LETTERS.charAt(random.nextInt(CODE_LETTERS.length())));
            }
            IssuerKeys.writePrivately(setupFile, code.toString().getBytes(StandardCharsets.US_ASCII));
        }
        LOG.info("nobody can sign in yet, the code for the first account is in {}", SETUP_FILE);
    }

    /** Creates the first account, and only that. */
    @Transactional
    void setUp(String code, String name, String password) throws IOException {
        sql.sql("LOCK TABLE organizer IN EXCLUSIVE MODE").update();
        if (isSetUp()) {
            throw new Refusal(Code.ALREADY_SET_UP, "there is an account already");
        }
        byte[] expected = Files.exists(setupFile) ? Files.readAllBytes(setupFile) : new byte[0];
        byte[] given = code == null ? new byte[0]
                : code.strip().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        if (expected.length == 0 || !MessageDigest.isEqual(expected, given)) {
            throw new Refusal(Code.WRONG_CREDENTIALS, "this is not the setup code");
        }
        add(name, password);
        Files.deleteIfExists(setupFile);
    }

    void add(String name, String password) {
        if (name == null || name.isBlank() || !name.equals(name.strip()) || name.length() > 60) {
            throw new Refusal(Code.INVALID_REQUEST, "NAME", "a name has 1 to 60 characters");
        }
        if (password == null || password.length() < SHORTEST_PASSWORD
                || password.getBytes(StandardCharsets.UTF_8).length > LONGEST_PASSWORD_BYTES) {
            throw new Refusal(Code.INVALID_REQUEST, "PASSWORD",
                    "a password has at least " + SHORTEST_PASSWORD + " characters and at most "
                            + LONGEST_PASSWORD_BYTES + " bytes");
        }
        try {
            sql.sql("INSERT INTO organizer (name, password) VALUES (:name, :password)")
                    .param("name", name).param("password", passwords.encode(password)).update();
        } catch (DuplicateKeyException e) {
            throw new Refusal(Code.ALREADY_SET_UP, "this name is taken");
        }
    }
}
