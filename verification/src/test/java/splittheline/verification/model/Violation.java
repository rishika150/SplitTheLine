package splittheline.verification.model;

/** The engine did something that the rules do not allow, or that the model did not predict. */
final class Violation extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Violation(String message) {
        super(message);
    }

    Violation(String message, Throwable cause) {
        super(message, cause);
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new Violation(message);
        }
    }
}
