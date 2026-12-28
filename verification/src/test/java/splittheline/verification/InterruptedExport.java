package splittheline.verification;

import java.nio.file.Path;
import java.util.Base64;
import splittheline.core.GrantChain;
import splittheline.core.SampleEvent;

/**
 * Runs in a child JVM. It stops on one side of the commit, reports what it holds and waits to be
 * killed. It never closes the database.
 */
final class InterruptedExport {
    enum StopAt { BEFORE_COMMIT, AFTER_COMMIT }

    static final String BARRIER = "AT_BARRIER";

    private InterruptedExport() {}

    public static void main(String[] args) throws Exception {
        StopAt stopAt = StopAt.valueOf(args[1]);
        SampleEvent event = new SampleEvent();
        HandoverStore store = HandoverStore.open(Path.of(args[0]));
        byte[] envelope = store.relinquish(
                bitmap -> GrantChain.of(event.sign(event.firstHop(bitmap))).encoded(),
                pending -> {
                    if (stopAt == StopAt.BEFORE_COMMIT) {
                        reportAndWait(event, pending);
                    }
                });
        reportAndWait(event, envelope);
    }

    private static void reportAndWait(SampleEvent event, byte[] envelope) throws Exception {
        Base64.Encoder base64 = Base64.getEncoder();
        System.out.println(String.join(" ", BARRIER,
                base64.encodeToString(event.manifestDigest()),
                base64.encodeToString(event.publicKey(SampleEvent.A).getEncoded()),
                base64.encodeToString(envelope)));
        System.out.flush();
        // Returns only if the parent goes away, so an abandoned child cannot linger or commit.
        System.in.read();
        Runtime.getRuntime().halt(2);
    }
}
