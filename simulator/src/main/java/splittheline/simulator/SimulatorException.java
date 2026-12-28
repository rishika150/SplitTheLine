package splittheline.simulator;

/** A request that a simulation did not carry out. Nothing in the simulation has changed. */
public final class SimulatorException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Stable names that a client may rely on. */
    public enum Code {
        INVALID_REQUEST,
        UNSUPPORTED_OPERATION,
        UNKNOWN_RUN,
        RUN_ACCESS_DENIED,
        /** The run was idle for too long and has been removed. */
        RUN_EXPIRED,
        /** The simulation has moved on since the client last looked. */
        STALE_COMMAND,
        /** The command ID was used before for something else. */
        COMMAND_ID_CONFLICT,
        /** The simulated world does not allow this now. The reason says why. */
        ACTION_NOT_POSSIBLE,
        /** This kind of run does not take this command, or it has ended. */
        WRONG_RUN_STATE,
        LIMIT_REACHED,
        INTERNAL_FAILURE
    }

    private final Code code;
    private final String reason;

    public SimulatorException(Code code, String message) {
        this(code, null, message);
    }

    SimulatorException(Code code, String reason, String message) {
        super(message);
        this.code = code;
        this.reason = reason;
    }

    static SimulatorException notPossible(Obstacle obstacle) {
        return new SimulatorException(
                Code.ACTION_NOT_POSSIBLE, obstacle.name(), obstacle.explanation());
    }

    public Code code() {
        return code;
    }

    /** More precise than the code, or null. */
    public String reason() {
        return reason;
    }
}
