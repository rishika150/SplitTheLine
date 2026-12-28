package splittheline.core;

import java.security.PublicKey;

/** A device enrolled in an event, with the only key its messages may be signed with. */
public record Device(int id, Role role, PublicKey key) {
    public enum Role {
        /** Holds groups from the start. May hand them over, and never receives one. */
        SCANNER(1),
        /** Starts with nothing. May receive a group, and may hand it on. */
        SPARE(2);

        private final int code;

        Role(int code) {
            this.code = code;
        }

        int code() {
            return code;
        }

        static Role of(int code) throws ProtocolException {
            for (Role role : values()) {
                if (role.code == code) {
                    return role;
                }
            }
            throw new ProtocolException(ProtocolException.Reason.BAD_ROLE);
        }
    }
}
