package splittheline.scanner.text

import splittheline.core.EventManifest
import splittheline.core.ProtocolException.Reason
import splittheline.core.TicketGroup
import splittheline.core.scanner.Decision
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.Outcome
import splittheline.scanner.Problem

/** What a volunteer has to do now. Each kind has a shape, a color and words of its own. */
enum class Kind { ADMIT, USED, ELSEWHERE, UNVERIFIED, STOP }

/** @param ticket only the number of a genuine ticket for this event */
data class Instruction(val kind: Kind, val headline: String, val ticket: Long?, val detail: String)

/** Device 1 is A, 2 is B, and so on. Beyond Z they keep their number. */
fun nameOf(device: Int): String = if (device in 1..26) ('A' + device - 1).toString() else "$device"

fun roleOf(manifest: EventManifest, device: Int): String =
    if (manifest.isSpare(device)) "Spare" else "Scanner"

/** The name on a lane's sign, which is never broken over two lines. */
fun nameOf(group: TicketGroup): String = group.label().replace(' ', '\u00a0')

fun ticketsOf(group: TicketGroup): String = "Tickets ${group.firstTicket()} to ${group.lastTicket()}"

fun instructionFor(decision: Decision, view: LocalSnapshot): Instruction {
    val ticket = decision.ticket().orElse(null)
    val lane = decision.group().map(::nameOf).orElse("")
    fun say(kind: Kind, headline: String, detail: String) = Instruction(kind, headline, ticket, detail)
    return when (val outcome = decision.outcome()) {
        Outcome.ADMITTED -> say(Kind.ADMIT, "Admit", lane)
        Outcome.ALREADY_ADMITTED -> say(
            Kind.USED, "Already used", "Do not admit. Somebody has entered with this ticket before.",
        )
        Outcome.WRONG_GROUP ->
            say(Kind.ELSEWHERE, "Go to $lane", "Do not admit here. Send them to the $lane sign.")
        Outcome.TRANSFER_PENDING, Outcome.AUTHORITY_TRANSFERRED -> {
            val status = decision.group().flatMap { view.group(it.index()) }.map { it.status() }.orElse(null)
            if (status == Status.REQUESTED) {
                say(
                    Kind.ELSEWHERE, "$lane is not here yet",
                    "Do not admit. This phone has asked for the lane and still needs its handover code.",
                )
            } else {
                say(
                    Kind.ELSEWHERE, "Go to $lane",
                    "Do not admit here. This phone gave the lane away. Send them to the $lane sign.",
                )
            }
        }
        Outcome.INVALID_TICKET -> say(
            Kind.UNVERIFIED, "Cannot verify", "Do not admit. This is not a genuine ticket for this event.",
        )
        Outcome.WRONG_EVENT ->
            say(Kind.UNVERIFIED, "Cannot verify", "Do not admit. This code belongs to another event.")
        Outcome.EVENT_NOT_OPEN ->
            say(Kind.STOP, "Stop scanning", "Do not admit. This phone has not been opened yet.")
        Outcome.EVENT_CLOSED ->
            say(Kind.STOP, "Stop scanning", "Do not admit. This phone has finished the event.")
        Outcome.STORAGE_FAILURE -> say(
            Kind.STOP, "Stop scanning",
            "Do not admit. Nothing could be saved. Scan the ticket again once. If this comes back, call" +
                " your supervisor.",
        )
        Outcome.OUTCOME_UNCERTAIN -> say(
            Kind.STOP, "Stop scanning",
            "Do not admit. It is not certain what was saved. Your supervisor has to check this ticket.",
        )
        else -> error("not an answer to a ticket: $outcome")
    }
}

/** Why a code for a handover or for setting up was not accepted. Nothing it claims is repeated. */
fun refusal(outcome: Outcome, reason: Reason? = null): String = when (reason) {
    Reason.WRONG_MANIFEST -> "It belongs to another event."
    Reason.BAD_SIGNATURE, Reason.BAD_SIGNATURE_ENCODING -> "It is not genuine. Its signature is wrong."
    Reason.WRONG_RECIPIENT -> "It is meant for another phone."
    Reason.UNKNOWN_DEVICE -> "It comes from a phone that is not part of this event."
    Reason.INELIGIBLE_DEVICE -> "It does not come from a spare."
    Reason.WRONG_SOURCE -> "It does not come from a phone that could have this lane."
    Reason.REPEATED_HOLDER -> "The lane would come back to a phone that had it before."
    Reason.USED_BIT_CLEARED -> "It has lost tickets that were used."
    Reason.BAD_LENGTH, Reason.BAD_TYPE, Reason.BAD_COUNT, Reason.BAD_VERSION ->
        "It is a different kind of code."
    null -> refusal(outcome)
    else -> "It breaks the rules of a handover."
}

private fun refusal(outcome: Outcome): String = when (outcome) {
    Outcome.WRONG_EVENT -> "It belongs to another event."
    Outcome.NOT_FOR_THIS_DEVICE -> "It is meant for another phone."
    Outcome.NOT_HOLDER -> "This phone does not have that lane."
    Outcome.NOT_ELIGIBLE -> "Only a spare can take over a lane, and only from a phone that can have it."
    Outcome.PRIOR_HOLDER -> "That phone has had this lane before, and a lane never comes back."
    Outcome.TRANSFER_LIMIT_REACHED -> "This lane has been handed over as often as it can be."
    Outcome.TRANSFER_PENDING, Outcome.AUTHORITY_TRANSFERRED ->
        "This phone has already given that lane to another phone."
    Outcome.NOT_REQUESTED -> "This phone has not asked for that lane."
    Outcome.WRONG_NONCE -> "It does not answer the request that this phone has made."
    Outcome.CONFLICTING_GRANT ->
        "It contradicts the handover code that this phone accepted before. Call your supervisor."
    Outcome.UNKNOWN_GRANT -> "It confirms a handover that this phone never made."
    Outcome.EVENT_NOT_OPEN -> "This phone has not been opened yet."
    Outcome.EVENT_CLOSED -> "This phone has finished the event."
    Outcome.REQUEST_OUTSTANDING -> "This phone still waits for a lane that it has asked for."
    Outcome.NOT_ENROLLED -> "This event does not include this phone. Show the organizer its code again."
    Outcome.OTHER_ENROLLMENT -> "This phone already belongs to another event."
    Outcome.INVALID_MANIFEST -> "It is not a genuine event code."
    Outcome.SIGNING_FAILED -> "This phone could not sign it, so nothing has happened. Try again."
    Outcome.STORAGE_FAILURE -> "It could not be saved, so nothing has happened. Try again."
    Outcome.OUTCOME_UNCERTAIN -> "It is not certain what was saved. Call your supervisor."
    else -> "It is not the code that is needed here."
}

fun describe(problem: Problem): String = when (problem) {
    Problem.KEY_MISSING ->
        "The key that this phone joined the event with is gone. Without it the phone cannot hand anything over."
    Problem.KEY_UNAVAILABLE ->
        "The phone does not give access to its key. Restart the phone once."
    Problem.RECORDS_MISSING ->
        "The records of this phone were removed. Nobody can tell which tickets it has admitted."
    Problem.RECORDS_DAMAGED ->
        "The records of this phone do not add up. They stay as they are, so that they can be examined."
    Problem.RECORDS_UNREADABLE ->
        "The records of this phone cannot be read. They stay as they are, so that they can be examined."
}

/** The receipt stays available after the lane has moved on, and then nobody may be admitted here. */
fun receiptHint(status: Status, from: String): String = "Let phone $from scan this receipt." +
    if (status == Status.ACTIVE) " You can start admitting before it does." else " It changes nothing here."

fun statusOf(status: Status): String = when (status) {
    Status.ACTIVE -> "Active on this phone"
    Status.REQUESTED -> "Asked for, not here yet"
    Status.SENT_UNCONFIRMED -> "Given away, no receipt yet"
    Status.SENT_CONFIRMED -> "Given away, receipt saved"
}
