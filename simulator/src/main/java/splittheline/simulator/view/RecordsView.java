package splittheline.simulator.view;

import java.util.List;

/** The signed records that one perspective has. */
public record RecordsView(String perspective, List<SignedRecordView> records) {

    /**
     * One signed record in readable form. Everything in it is what the bytes say, and nothing of it is
     * secret. There is no private key anywhere in it.
     *
     * @param message the ID of the message, which only the observer has
     * @param entry the entry of the journal that contains it, or null
     * @param forgery what it is, if it is not genuine. Only the observer knows.
     * @param size of the whole record with its signatures, in bytes
     * @param parts one for each signature. Empty if the bytes cannot be read.
     * @param valid whether the protocol's own check accepts it for whom it names
     * @param problem why it does not, or null
     */
    public record SignedRecordView(
            String type, String message, Long entry, String forgery, int size, List<Part> parts,
            boolean valid, String problem) {}

    /**
     * @param digest SHA-256 of what is signed
     * @param signer who should have signed it
     */
    public record Part(String digest, String signer, List<Field> fields) {}

    public record Field(String name, String value) {}
}
