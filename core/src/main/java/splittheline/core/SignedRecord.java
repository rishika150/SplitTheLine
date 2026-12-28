package splittheline.core;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import splittheline.core.ProtocolException.Reason;

/** The exact bytes of a record, then a signature length byte and a signature over all of them. */
final class SignedRecord {
    private final byte[] record;
    private final byte[] signature;

    private SignedRecord(byte[] record, byte[] signature) throws ProtocolException {
        EcdsaP256.requireCanonicalDer(signature);
        this.record = record;
        this.signature = signature;
    }

    static SignedRecord sign(byte[] record, RecordSigner signer)
            throws GeneralSecurityException, ProtocolException {
        return new SignedRecord(record.clone(), signer.sign(record.clone()).clone());
    }

    static SignedRecord decode(byte[] envelope, int recordSize, int type) throws ProtocolException {
        Wire.requireHeader(envelope, type);
        ByteBuffer in = ByteBuffer.wrap(envelope);
        byte[] record = Wire.take(in, recordSize);
        int signatureSize = Byte.toUnsignedInt(Wire.take(in, 1)[0]);
        byte[] signature = Wire.take(in, signatureSize);
        Wire.require(!in.hasRemaining(), Reason.BAD_LENGTH);
        return new SignedRecord(record, signature);
    }

    void verify(PublicKey key) throws ProtocolException {
        EcdsaP256.verify(key, record, signature);
    }

    byte[] encoded() {
        return ByteBuffer.allocate(record.length + 1 + signature.length)
                .put(record).put((byte) signature.length).put(signature).array();
    }

    /** SHA-256 of the unsigned record, so signing it again does not change its identity. */
    byte[] id() {
        return Wire.sha256(record);
    }

    /** A read-only view of the record, for reading fields at their offsets. */
    ByteBuffer fields() {
        return ByteBuffer.wrap(record).asReadOnlyBuffer();
    }

    byte[] bytes(int at, int size) {
        byte[] out = new byte[size];
        System.arraycopy(record, at, out, 0, size);
        return out;
    }
}
