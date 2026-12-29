package splittheline.organizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import splittheline.core.Fingerprint;
import splittheline.core.ProtocolException;
import splittheline.core.TicketGroup;
import splittheline.qr.QrSymbol;

/**
 * Prepares a made-up event for real phones, so that the scanner app can be tried without an
 * organizer's service. It takes a picture of each phone's own code and writes the codes that the
 * phones and the door need:
 *
 * <pre>
 * organizer-fixture OUTPUT TICKETS A=a.png E=e.png F=f.png
 * </pre>
 *
 * TICKETS is a list such as {@code 1-5,126-150,300}. The output directory must not exist yet.
 */
public final class OrganizerFixture {
    private OrganizerFixture() {}

    public static void main(String[] arguments) throws Exception {
        if (arguments.length < 3) {
            System.err.println("usage: OUTPUT TICKETS A=a.png [E=e.png ...]");
            System.exit(2);
        }
        Map<Integer, PublicKey> phones = new TreeMap<>();
        for (int i = 2; i < arguments.length; i++) {
            String[] parts = arguments[i].split("=", 2);
            int device = parts.length == 2 ? FixtureEvent.deviceNamed(parts[0]) : 0;
            if (device == 0 || phones.containsKey(device)) {
                throw new IllegalArgumentException("not a phone from A to F: " + arguments[i]);
            }
            phones.put(device, keyIn(Path.of(parts[1])));
            System.out.printf("Phone %s has the key %s%n",
                    parts[0], Fingerprint.of(phones.get(device)));
        }
        FixtureEvent event = write(Path.of(arguments[0]), numbers(arguments[1]), phones);
        System.out.printf("Event %s%n", Fingerprint.of(event.manifest()));
        System.out.printf("Open %s%n", Path.of(arguments[0], "index.html").toAbsolutePath());
    }

    static FixtureEvent write(Path output, List<Long> tickets, Map<Integer, PublicKey> phones)
            throws IOException, GeneralSecurityException, ProtocolException {
        FixtureEvent event = new FixtureEvent(phones);
        Files.createDirectory(output);
        Pictures.write(QrSymbol.ofEvent(event.signedManifest()), output.resolve("event.png"));
        Pictures.write(QrSymbol.of(event.start()), output.resolve("start.png"));
        for (long number : tickets) {
            Pictures.write(QrSymbol.of(event.ticket(number)), ticketFile(output, number));
        }
        Files.writeString(output.resolve("index.html"), page(event, tickets));
        return event;
    }

    static Path ticketFile(Path output, long number) {
        return output.resolve("ticket-" + number + ".png");
    }

    static PublicKey keyIn(Path picture) throws IOException, GeneralSecurityException {
        return KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(Pictures.read(picture)));
    }

    static List<Long> numbers(String ranges) {
        List<Long> numbers = new ArrayList<>();
        for (String range : ranges.split(",")) {
            String[] ends = range.split("-", 2);
            long first = Long.parseLong(ends[0]);
            long last = ends.length == 1 ? first : Long.parseLong(ends[1]);
            for (long number = first; number <= last; number++) {
                numbers.add(number);
            }
        }
        return numbers;
    }

    private static String page(FixtureEvent event, List<Long> tickets) {
        StringBuilder page = new StringBuilder("""
                <!doctype html>
                <html lang="en">
                <meta charset="utf-8">
                <title>Made-up event</title>
                <style>
                  body { font: 16px/1.5 system-ui, sans-serif; margin: 2rem; color: #14121f }
                  img { display: block; width: 100%; image-rendering: pixelated }
                  .setup { width: 480px; margin: 1rem 0 3rem }
                  .tickets { display: grid; grid-template-columns: repeat(3, 1fr); gap: 2rem }
                  figure { margin: 0; break-inside: avoid; text-align: center }
                  strong { font-size: 1.4rem }
                </style>
                """);
        page.append("<h1>Event ").append(Fingerprint.of(event.manifest())).append("</h1>\n")
                .append("<p>Made up, for trying the scanner app. Each phone has to show the same")
                .append(" numbers before it joins.</p>\n")
                .append("<h2>1. Event code</h2>\n<img class=\"setup\" src=\"event.png\" alt=\"\">\n")
                .append("<h2>2. Opening code</h2>\n")
                .append("<img class=\"setup\" src=\"start.png\" alt=\"\">\n")
                .append("<h2>3. Tickets</h2>\n<div class=\"tickets\">\n");
        for (long number : tickets) {
            TicketGroup group = event.manifest().groupOfTicket(number);
            page.append("<figure><img src=\"").append(ticketFile(Path.of(""), number))
                    .append("\" alt=\"\"><strong>").append(number).append("</strong><br>")
                    .append(group.label()).append("</figure>\n");
        }
        return page.append("</div>\n").toString();
    }
}
