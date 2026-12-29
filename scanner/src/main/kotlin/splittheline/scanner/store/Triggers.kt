package splittheline.scanner.store

/**
 * The engine never attempts any of the following. These make sure that nothing else can. They are part
 * of the schema, so a change to one needs a migration.
 */
internal val TRIGGERS: List<String> =
    refuse("journal_entries_never_change", "UPDATE ON journal", "a journal entry cannot change") +
        refuse("journal_entries_are_never_removed", "DELETE ON journal", "a journal entry cannot be removed") +
        refuse(
            "a_group_given_up_stays_given_up", "UPDATE ON holding", "the group was given up",
            "OLD.live = 0",
        ) +
        refuse("holdings_are_never_removed", "DELETE ON holding", "a holding cannot be removed") +
        refuse(
            "a_grant_is_fixed_and_acknowledged_once", "UPDATE ON outgoing_grant",
            "a grant cannot change",
            "OLD.receipt IS NOT NULL OR NEW.envelope IS NOT OLD.envelope",
        ) +
        refuse("grants_are_never_removed", "DELETE ON outgoing_grant", "a grant cannot be removed") +
        refuse("admissions_never_change", "UPDATE ON admission", "an admission cannot change") +
        refuse("admissions_are_never_removed", "DELETE ON admission", "an admission cannot be removed") +
        refuse(
            "a_closed_event_stays_closed", "UPDATE ON enrollment", "the event is closed",
            "OLD.phase = 'CLOSED'",
        ) +
        refuse("the_enrollment_is_never_removed", "DELETE ON enrollment", "the enrollment cannot be removed") +
        // Room cannot declare a CHECK.
        check(
            "enrollment",
            "NEW.id = 1 AND NEW.phase IN ('READY', 'OPEN', 'CLOSED')" +
                " AND (NEW.phase = 'CLOSED') = (NEW.final_head IS NOT NULL)",
        ) +
        check(
            "journal",
            "NEW.sequence >= 1 AND length(NEW.previous_digest) = 32" +
                " AND length(NEW.operation_id) = 32 AND length(NEW.digest) = 32",
        ) +
        check("holding", "NEW.live IN (0, 1) AND length(NEW.used) = 16 AND NEW.version >= 1") +
        check("request", "length(NEW.nonce) = 16") +
        check("outgoing_grant", "length(NEW.grant_id) = 32") +
        check("incoming_grant", "length(NEW.grant_id) = 32")

private fun refuse(name: String, change: String, message: String, condition: String? = null) =
    listOf(
        "CREATE TRIGGER $name BEFORE $change" +
            (condition?.let { " WHEN $it" } ?: "") +
            " BEGIN SELECT RAISE(ABORT, '$message'); END",
    )

private fun check(table: String, condition: String): List<String> =
    listOf("INSERT", "UPDATE").flatMap { change ->
        refuse(
            "${table}_is_well_formed_on_${change.lowercase()}", "$change ON $table",
            "not a valid row of $table", "NOT ($condition)",
        )
    }
