package splittheline.simulator.view;

/**
 * An action by name. Fields that it does not use are null.
 *
 * @param forgery the name of one of the prepared records that are not genuine
 */
public record ActionView(
        String type, String scanner, Long ticket, String group, String from, String message,
        String to, Integer actions, String forgery) {

    public ActionView(String type, String scanner, Long ticket, String group, String from,
            String message, String to, Integer actions) {
        this(type, scanner, ticket, group, from, message, to, actions, null);
    }
}
