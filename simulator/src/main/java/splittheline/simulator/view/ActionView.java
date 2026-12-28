package splittheline.simulator.view;

/** An action by name. Fields that it does not use are null. */
public record ActionView(
        String type, String scanner, Long ticket, String group, String from, String message,
        String to, Integer actions) {}
