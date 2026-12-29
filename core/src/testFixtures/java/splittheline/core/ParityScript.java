package splittheline.core;

import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_01;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;

/**
 * One fixed history of a lane that goes from A to E to F, with copies, lost and repeated messages,
 * forgeries and restarts. Every platform plays it with its own storage and its own keys, and has to
 * write the same account of it, line by line. Signatures, nonces and digests are never the same, so
 * the account does not contain them.
 */
public final class ParityScript {
    /** What a platform brings. A closed store that is opened again has to have kept everything. */
    public interface Platform {
        ScannerStore open(int device) throws StoreException;

        void close(int device) throws StoreException;

        PublicKey key(int device);

        RecordSigner signer(int device);
    }

    // Positions whose change only the signature can give away.
    private static final int TICKET_NUMBER = 37;
    private static final int REQUEST_NONCE = 42;
    private static final int GRANT_BITMAP = 92;

    private final Platform platform;
    private final Venue venue;
    private final Map<Integer, Scanner> scanners = new TreeMap<>();
    private final List<String> account = new ArrayList<>();

    private ParityScript(Platform platform) {
        this.platform = platform;
        this.venue = new Venue(UUID.randomUUID(), 1_000, 4, 2, 2, platform::key);
    }

    /** The account that every platform has to come to. */
    public static List<String> expected() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                ParityScript.class.getResourceAsStream("parity-v1.txt"),
                StandardCharsets.UTF_8))) {
            return in.lines().collect(Collectors.toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static List<String> play(Platform platform) throws StoreException, RecoveryException {
        ParityScript script = new ParityScript(platform);
        script.play();
        return script.account;
    }

    private void play() throws StoreException, RecoveryException {
        for (int device : new int[] {A, B, E, F}) {
            join(device);
        }
        admit(A, 145);
        admit(A, 145);
        admit(E, 145);
        admit(B, 145);
        admit(A, 1);
        admit(A, 125);
        admit(A, 126);
        admit(B, 1000);
        run(A, "a changed ticket", new Command.Admit(changed(venue.ticket(146), TICKET_NUMBER)));
        run(A, "a ticket of another event", new Command.Admit(Venue.northLawn().ticket(146)));

        run(B, "ask for a lane as a scanner", new Command.Request(BLUE_02, A));
        Bytes request = run(E, "ask A for Blue 02", new Command.Request(BLUE_02, A));
        restart(E);
        same(request, run(E, "ask A for Blue 02 again", new Command.Request(BLUE_02, A)));
        admit(E, 146);
        run(B, "release for a request to A", new Command.Export(request));
        run(A, "release for a changed request", new Command.Export(changed(request, REQUEST_NONCE)));
        Bytes grant = run(A, "release Blue 02 to E", new Command.Export(request));
        restart(A);
        same(grant, run(A, "release Blue 02 to E again", new Command.Export(request)));
        admit(A, 146);
        admit(A, 145);
        admit(A, 2);

        run(F, "take a code for E", new Command.Import(grant));
        run(E, "take a changed code", new Command.Import(changed(grant, GRANT_BITMAP)));
        Bytes receipt = run(E, "take Blue 02", new Command.Import(grant));
        restart(E);
        admit(E, 145);
        admit(E, 146);
        same(receipt, run(E, "take Blue 02 again", new Command.Import(grant)));
        admit(E, 146);
        restart(A);
        admit(A, 147);

        run(A, "ask for Blue 02 back", new Command.Request(BLUE_02, E));
        Bytes onward = run(F, "ask E for Blue 02", new Command.Request(BLUE_02, E));
        Bytes twoHops = run(E, "release Blue 02 to F", new Command.Export(onward));
        Bytes last = run(F, "take Blue 02", new Command.Import(twoHops));
        same(receipt, run(E, "take the first code once more", new Command.Import(grant)));
        run(E, "a receipt for A", new Command.Acknowledge(receipt));
        run(E, "a receipt from F", new Command.Acknowledge(last));
        run(E, "a receipt from F again", new Command.Acknowledge(last));
        run(A, "a late receipt from E", new Command.Acknowledge(receipt));
        for (int device : new int[] {A, E, F}) {
            restart(device);
            admit(device, 145);
            admit(device, 146);
            admit(device, 147);
        }
        Bytes third = run(E, "ask for Blue 02 after having had it", new Command.Request(BLUE_02, F));
        note(third == null ? "nothing to show" : "a third hop was offered");
        run(E, "ask A for Blue 01", new Command.Request(BLUE_01, A));
        run(E, "finish with an open request", new Command.Close());
        run(F, "finish", new Command.Close());
        run(F, "finish again", new Command.Close());
        admit(F, 148);
        for (int device : new int[] {A, B, E, F}) {
            restart(device);
            note(name(device) + " journal " + scanners.get(device).journalAfter(0).stream()
                    .map(entry -> entry.kind().name()).collect(Collectors.joining(" ")));
            platform.close(device);
        }
    }

    private void join(int device) throws StoreException, RecoveryException {
        Decision first = enroll(device);
        Decision second = enroll(device);
        note(name(device) + " joins: " + first.outcome() + ", " + second.outcome());
        reopen(device);
        admit(device, 1);
        run(device, "open", new Command.Start(venue.start()));
        run(device, "open again", new Command.Start(venue.start()));
    }

    private Decision enroll(int device) throws StoreException {
        ScannerStore store = platform.open(device);
        Decision decision = Scanner.enroll(store, venue.signedManifest().toByteArray(),
                Venue.issuerKey(), device, platform.key(device), ParityScript::unexpected);
        platform.close(device);
        return decision;
    }

    private void restart(int device) throws StoreException, RecoveryException {
        LocalSnapshot before = scanners.get(device).snapshot();
        platform.close(device);
        reopen(device);
        note(name(device) + " restarts"
                + (before.equals(scanners.get(device).snapshot()) ? "" : ", AND HAS CHANGED"));
    }

    private void reopen(int device) throws StoreException, RecoveryException {
        scanners.put(device, Scanner.open(platform.open(device), platform.signer(device),
                NonceSource.secure(), ParityScript::unexpected));
    }

    private void admit(int device, long ticket) throws StoreException {
        run(device, "ticket " + ticket, new Command.Admit(venue.ticket(ticket)));
    }

    private Bytes run(int device, String what, Command command) throws StoreException {
        Decision decision = scanners.get(device).execute(command);
        note(name(device) + " " + what + ": " + decision.outcome()
                + decision.ticket().map(ticket -> " ticket=" + ticket).orElse("")
                + decision.group().map(group -> " lane=" + group.label()).orElse("")
                + decision.detail().map(reason -> " because=" + reason).orElse("")
                + " | " + describe(scanners.get(device).snapshot()));
        return decision.message().orElse(null);
    }

    private static String describe(LocalSnapshot view) {
        return view.phase() + " journal=" + view.journalLength()
                + view.lastAdmission().map(ticket -> " last=" + ticket).orElse("")
                + view.groups().stream().map(ParityScript::describe).collect(Collectors.joining());
    }

    private static String describe(LocalSnapshot.GroupView view) {
        return ", " + view.group().label() + " " + view.status()
                + view.used().map(used -> " used=" + used).orElse("")
                + view.messages().stream().map(message -> " " + message.type() + "->"
                        + name(message.to())).collect(Collectors.joining());
    }

    private void same(Bytes first, Bytes second) {
        note(first.equals(second) ? "the same bytes" : "OTHER BYTES");
    }

    private void note(String line) {
        account.add(line);
    }

    private static Bytes changed(Bytes message, int at) {
        byte[] bytes = message.toByteArray();
        bytes[at] ^= 1;
        return Bytes.of(bytes);
    }

    private static String name(int device) {
        return String.valueOf((char) ('A' + device - 1));
    }

    private static void unexpected(Outcome failure, Exception cause) {
        throw new AssertionError(failure.name(), cause);
    }
}
