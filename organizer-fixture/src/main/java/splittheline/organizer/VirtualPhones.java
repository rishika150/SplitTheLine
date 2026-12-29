package splittheline.organizer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.FinalHead;
import splittheline.core.RecordSigner;
import splittheline.core.SignedManifest;
import splittheline.core.TicketGroup;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Scanner;
import splittheline.evidence.EvidenceBatch;
import splittheline.evidence.EvidenceFile;
import splittheline.evidence.RefusedScan;
import splittheline.qr.QrSymbol;
import splittheline.sqlite.SqliteScannerStore;

/**
 * Phones without a phone, for trying an organizer and for its tests. Each has the real engine and a
 * database and a key of its own in a directory, and deals in the same pictures and files as the app. One
 * command per line on standard input, one answer per line on standard output:
 *
 * <pre>
 * A key a.png               writes the code of a new phone
 * A join event.png          joins the event in the picture
 * A start start.png         opens
 * A admit ticket.png        prints what a volunteer would see
 * E ask A 1 request.png     asks A for the lane at position 1
 * A release request.png grant.png
 * E take grant.png receipt.png
 * A confirm receipt.png
 * A finish                  closes the event on this phone
 * A save a.evidence         writes everything it has
 * A copy X                  from now on X is A as it is now, like a backup that was restored
 * </pre>
 *
 * <p>The keys are plain files. These phones are for made-up events only.
 */
public final class VirtualPhones {
    private final Path directory;
    private final Map<String, Phone> phones = new TreeMap<>();

    private VirtualPhones(Path directory) {
        this.directory = directory;
    }

    public static void main(String[] arguments) throws Exception {
        VirtualPhones phones = new VirtualPhones(Path.of(arguments[0]));
        Files.createDirectories(phones.directory);
        BufferedReader in = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            if (!line.isBlank()) {
                String answer;
                try {
                    answer = phones.run(line.strip().split(" +"));
                } catch (IOException | RuntimeException e) {
                    answer = "ERROR " + e.getMessage();
                }
                System.out.println(answer);
                System.out.flush();
            }
        }
    }

    private String run(String[] words) throws Exception {
        Phone phone = phones.computeIfAbsent(words[0], Phone::new);
        switch (words[1]) {
            case "key" -> {
                Pictures.write(QrSymbol.of(phone.key().getPublic().getEncoded()), Path.of(words[2]));
                return "OK";
            }
            case "join" -> {
                return phone.join(Pictures.read(Path.of(words[2])));
            }
            case "start" -> {
                return phone.carryOut(new Command.Start(read(words[2])), null);
            }
            case "admit" -> {
                return phone.admit(read(words[2]));
            }
            case "ask" -> {
                return phone.carryOut(new Command.Request(Long.parseLong(words[3]),
                        FixtureEvent.deviceNamed(words[2])), words[4]);
            }
            case "release" -> {
                return phone.carryOut(new Command.Export(read(words[2])), words[3]);
            }
            case "take" -> {
                return phone.carryOut(new Command.Import(read(words[2])), words[3]);
            }
            case "confirm" -> {
                return phone.carryOut(new Command.Acknowledge(read(words[2])), null);
            }
            case "finish" -> {
                return phone.carryOut(new Command.Close(), null);
            }
            case "save" -> {
                Files.write(Path.of(words[2]), phone.evidence());
                return "OK";
            }
            case "copy" -> {
                phones.put(words[2], phone.copy(words[2]));
                return "OK";
            }
            default -> throw new IllegalArgumentException("unknown command " + words[1]);
        }
    }

    private static Bytes read(String picture) throws IOException {
        return Bytes.of(Pictures.read(Path.of(picture)));
    }

    private final class Phone {
        private final String name;
        private final List<RefusedScan> refused = new ArrayList<>();
        private KeyPair key;
        private SqliteScannerStore store;
        private Scanner scanner;

        Phone(String name) {
            this.name = name;
        }

        private Path file(String kind) {
            return directory.resolve(name + "." + kind);
        }

        KeyPair key() throws Exception {
            if (key == null && Files.exists(file("private"))) {
                KeyFactory factory = KeyFactory.getInstance("EC");
                key = new KeyPair(
                        factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(file("public")))),
                        factory.generatePrivate(
                                new PKCS8EncodedKeySpec(Files.readAllBytes(file("private")))));
            }
            if (key == null) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
                generator.initialize(new ECGenParameterSpec("secp256r1"));
                key = generator.generateKeyPair();
                Files.write(file("private"), key.getPrivate().getEncoded());
                Files.write(file("public"), key.getPublic().getEncoded());
            }
            return key;
        }

        private Scanner scanner() throws Exception {
            if (scanner == null) {
                if (store == null) {
                    store = SqliteScannerStore.open(file("db"));
                }
                scanner = Scanner.open(store, RecordSigner.with(key().getPrivate()),
                        NonceSource.secure(), (failure, cause) -> { });
            }
            return scanner;
        }

        String join(byte[] event) throws Exception {
            EventManifest manifest = SignedManifest.decode(event).manifest();
            int device = manifest.devices().stream()
                    .filter(one -> isMine(one.key()))
                    .findFirst().orElseThrow(
                            () -> new IllegalArgumentException("this phone is not part of the event")).id();
            store = SqliteScannerStore.open(file("db"));
            return Scanner.enroll(store, event, manifest.issuerKey(), device, key().getPublic(),
                    (failure, cause) -> { }).outcome().name();
        }

        private boolean isMine(PublicKey other) {
            try {
                return Arrays.equals(other.getEncoded(), key().getPublic().getEncoded());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        String carryOut(Command command, String picture) throws Exception {
            Decision decision = scanner().execute(command);
            if (picture != null && decision.message().isPresent()) {
                Pictures.write(QrSymbol.of(decision.message().get().toByteArray()), Path.of(picture));
            }
            return decision.outcome().name();
        }

        String admit(Bytes ticket) throws Exception {
            Decision decision = scanner().execute(new Command.Admit(ticket));
            Optional<RefusedScan.Reason> reason = RefusedScan.reasonOf(decision);
            if (reason.isPresent()) {
                refused.add(new RefusedScan(refused.size() + 1L, scanner().snapshot().journalLength(),
                        reason.get(), decision.ticket()));
            }
            return decision.outcome()
                    + decision.ticket().map(number -> " " + number).orElse("")
                    + decision.group().map(TicketGroup::label).map(label -> " " + label).orElse("");
        }

        byte[] evidence() throws Exception {
            LocalSnapshot view = scanner().snapshot();
            Optional<FinalHead> head = view.finalHead().isPresent()
                    ? Optional.of(FinalHead.decode(view.finalHead().get().toByteArray()))
                    : Optional.empty();
            return EvidenceFile.write(EvidenceBatch.split(scanner().manifest(), scanner().device(),
                    scanner().journalAfter(0), refused, head, RecordSigner.with(key().getPrivate())));
        }

        Phone copy(String other) throws Exception {
            store.close();
            store = null;
            scanner = null;
            Phone copy = new Phone(other);
            for (String kind : List.of("db", "private", "public")) {
                Files.copy(file(kind), copy.file(kind));
            }
            return copy;
        }
    }
}
