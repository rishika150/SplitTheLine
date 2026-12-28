package splittheline.verification.model;

/**
 * One generated command, in terms that mean the same in any run. A request is named by its group,
 * source and recipient, and a grant or receipt by its group and hop. If that message does not exist
 * when the step is reached, the step does nothing, so any part of a sequence can be left out.
 *
 * @param device the device that acts
 */
record Step(Op op, int device, int first, int second, int third, Fault fault) {
    enum Op {
        /** Admit ticket {@code first}. */
        ADMIT,
        /** Present ticket {@code first} with a damaged signature. */
        ADMIT_FORGED,
        /** Present ticket {@code first} of another event. */
        ADMIT_FOREIGN,
        /** Ask for group {@code first} from device {@code second}. */
        REQUEST,
        /** Deliver the request for group {@code first} from {@code third} to {@code second}. */
        EXPORT,
        /** Deliver grant {@code second} of group {@code first}. */
        IMPORT,
        /** Deliver the same grant with one changed bit. */
        IMPORT_DAMAGED,
        /** Deliver the receipt for grant {@code second} of group {@code first}. */
        ACKNOWLEDGE,
        START,
        ENROLL_AGAIN,
        RESTART,
        CLOSE
    }

    enum Fault { NONE, LOST, COMMITTED_UNKNOWN, LOST_UNKNOWN, BAD_SIGNATURE }

    static Step of(Op op, int device, int... details) {
        return new Step(op, device,
                details.length > 0 ? details[0] : 0,
                details.length > 1 ? details[1] : 0,
                details.length > 2 ? details[2] : 0,
                Fault.NONE);
    }

    Step with(Fault fault) {
        return new Step(op, device, first, second, third, fault);
    }

    /** The form in which a failing sequence is printed and kept. */
    @Override
    public String toString() {
        return op + " " + device + " " + first + " " + second + " " + third + " " + fault;
    }

    static Step parse(String text) {
        String[] words = text.trim().split(" ");
        return new Step(Op.valueOf(words[0]), Integer.parseInt(words[1]),
                Integer.parseInt(words[2]), Integer.parseInt(words[3]), Integer.parseInt(words[4]),
                Fault.valueOf(words[5]));
    }
}
