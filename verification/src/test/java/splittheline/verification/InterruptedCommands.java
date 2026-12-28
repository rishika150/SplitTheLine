package splittheline.verification;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import splittheline.core.Bytes;
import splittheline.core.RecordSigner;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.sqlite.SqliteScannerStore;

/**
 * Runs in a child JVM on a database that the parent has prepared. The parent sends the device's key
 * and then commands, all over standard input. The child is always killed and never closes anything.
 */
final class InterruptedCommands {
    enum StopAt {
        BEFORE_COMMIT,
        /** Committed, but the engine has not been told yet. */
        AFTER_COMMIT,
        /** Runs every command and prints each outcome, until it is killed. */
        NOWHERE
    }

    static final String BARRIER = "AT_BARRIER";
    static final String READY = "READY";

    private InterruptedCommands() {}

    public static void main(String[] arguments) throws Exception {
        StopAt stopAt = StopAt.valueOf(arguments[1]);
        BufferedReader in = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(in.readLine())));

        ScannerStore store = SqliteScannerStore.open(Path.of(arguments[0]));
        if (stopAt == StopAt.BEFORE_COMMIT) {
            store = new PausingStore(store, () -> waitToBeKilled(in));
        } else if (stopAt == StopAt.AFTER_COMMIT) {
            store = pausingAfterCommit(store, in);
        }
        Scanner scanner = Scanner.open(store, RecordSigner.with(key), NonceSource.secure(),
                (failure, cause) -> cause.printStackTrace());
        print(READY);
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            Decision decision = scanner.execute(command(line.split(" ")));
            print(decision.outcome() + " " + decision.ticket().orElse(0L));
        }
        Runtime.getRuntime().halt(2);
    }

    static String line(Command command) {
        if (command instanceof Command.Admit admit) {
            return "ADMIT " + base64(admit.ticket());
        } else if (command instanceof Command.Export export) {
            return "EXPORT " + base64(export.request());
        } else if (command instanceof Command.Import grant) {
            return "IMPORT " + base64(grant.grantChain());
        } else if (command instanceof Command.Acknowledge receipt) {
            return "ACKNOWLEDGE " + base64(receipt.receipt());
        } else if (command instanceof Command.Request request) {
            return "REQUEST " + request.group() + " " + request.source();
        } else if (command instanceof Command.Close) {
            return "CLOSE";
        }
        throw new IllegalArgumentException(command.toString());
    }

    private static Command command(String[] words) {
        return switch (words[0]) {
            case "ADMIT" -> new Command.Admit(bytes(words[1]));
            case "EXPORT" -> new Command.Export(bytes(words[1]));
            case "IMPORT" -> new Command.Import(bytes(words[1]));
            case "ACKNOWLEDGE" -> new Command.Acknowledge(bytes(words[1]));
            case "REQUEST" ->
                    new Command.Request(Long.parseLong(words[1]), Integer.parseInt(words[2]));
            case "CLOSE" -> new Command.Close();
            default -> throw new IllegalArgumentException(words[0]);
        };
    }

    private static ScannerStore pausingAfterCommit(ScannerStore store, BufferedReader in) {
        return new ScannerStore() {
            @Override
            public <T> T write(Work<T> work) throws StoreException {
                T result = store.write(work);
                waitToBeKilled(in);
                return result;
            }

            @Override
            public <T> T read(Work<T> work) throws StoreException {
                return store.read(work);
            }
        };
    }

    /** Ends the process if the parent goes away, so an abandoned child cannot linger or commit. */
    private static void waitToBeKilled(BufferedReader in) {
        print(BARRIER);
        try {
            in.readLine();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Runtime.getRuntime().halt(2);
        }
    }

    private static void print(String line) {
        System.out.println(line);
        System.out.flush();
    }

    private static String base64(Bytes bytes) {
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private static Bytes bytes(String base64) {
        return Bytes.of(Base64.getDecoder().decode(base64));
    }
}
