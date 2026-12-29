package splittheline.scanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import splittheline.core.TicketGroup
import splittheline.core.scanner.LocalSnapshot.GroupView
import splittheline.core.scanner.LocalSnapshot.Message
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.scanner.Desk
import splittheline.scanner.Place
import splittheline.scanner.Purpose
import splittheline.scanner.Release
import splittheline.scanner.StationState
import splittheline.scanner.message
import splittheline.scanner.possibleSources
import splittheline.scanner.text.nameOf
import splittheline.scanner.text.receiptHint
import splittheline.scanner.text.statusOf
import splittheline.scanner.text.ticketsOf

@Composable
fun LanesScreen(state: StationState.Working, desk: Desk) {
    val spare = state.manifest.isSpare(state.view.device())
    Page(
        "Lanes", desk::back, nameOf(state.view.device()),
        actions = { if (spare) MainButton("Take over a lane") { desk.go(Place.Ask) } },
    ) {
        if (state.view.groups().isEmpty()) {
            Body("This phone has no lane. As a spare it can take one over from another phone.", Colors.ink)
        }
        for (view in state.view.groups()) {
            Surface({ desk.go(Place.Lane(view.group().index())) }, color = Colors.page) {
                Panel(edge = if (view.status() == Status.ACTIVE) Colors.irisEdge else Colors.line) {
                    LaneTitle(view.group())
                    LaneStatus(view)
                }
            }
        }
        if (!spare) {
            Body("Tap a lane to give it to a spare. This phone cannot take lanes over.")
        }
    }
}

@Composable
private fun LaneTitle(group: TicketGroup) = Row(
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    LaneMark()
    Text(nameOf(group), style = MaterialTheme.typography.headlineSmall)
    Text(ticketsOf(group), style = MaterialTheme.typography.bodySmall, color = Colors.inkSoft)
}

@Composable
private fun LaneStatus(view: GroupView) = Row(
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (view.status() == Status.ACTIVE) {
        Drawing(Shape.CHECK, 20.dp, Colors.iris)
    } else {
        Drawing(Shape.LOCK, 20.dp, Colors.peach)
    }
    val used = view.used().map { it.count() }.orElse(0)
    val count = if (view.status() == Status.ACTIVE) " · $used used, ${view.group().size() - used} left" else ""
    Text(
        statusOf(view.status()) + count,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** One lane on this phone. Which step comes next follows from the stored records alone. */
@Composable
fun LaneScreen(group: Long, state: StationState.Working, desk: Desk) {
    val view = state.view.group(group).orElse(null) ?: return Page("Lane", desk::back) {
        Body("This phone has nothing on record about this lane.")
    }
    val label = nameOf(view.group())
    fun read(purpose: Purpose) = desk.go(Place.Read(purpose, group))
    val request = view.message(Message.Type.REQUEST)
    val grant = view.message(Message.Type.GRANT)
    val receipt = view.message(Message.Type.RECEIPT)
    Page(
        label, desk::back, nameOf(state.view.device()),
        actions = {
            when (view.status()) {
                Status.REQUESTED -> MainButton("Scan the handover code") { read(Purpose.GRANT) }
                Status.SENT_UNCONFIRMED -> {
                    MainButton("Scan the receipt") { read(Purpose.RECEIPT) }
                    OtherButton("Back to scanning") { desk.go(Place.Door) }
                }
                Status.ACTIVE -> {
                    MainButton("Scan tickets") { desk.go(Place.Door) }
                    if (group in state.movable) {
                        OtherButton("Give this lane to a spare") { read(Purpose.REQUEST) }
                    }
                }
                Status.SENT_CONFIRMED -> MainButton("Back to scanning") { desk.go(Place.Door) }
            }
        },
    ) {
        LaneStatus(view)
        when (view.status()) {
            Status.REQUESTED -> if (request != null) {
                val from = nameOf(request.to())
                Body("1. Show this request to phone $from. Its volunteer scans it.", Colors.ink)
                CodeCard(request.envelope(), "Request for $label, for phone $from")
                Body("2. Then scan the handover code that $from shows you.", Colors.ink)
                Body("Keep this phone available until then. The code can only be used here.")
            }
            Status.SENT_UNCONFIRMED -> if (grant != null) {
                val to = nameOf(grant.to())
                Body("1. Let phone $to scan this handover code.", Colors.ink)
                CodeCard(grant.envelope(), "Handover code of $label, for phone $to")
                Body("2. Then scan the receipt that $to shows you.", Colors.ink)
                Panel(edge = Colors.peach) {
                    Text("This phone stays locked for $label", style = MaterialTheme.typography.titleLarge)
                    Body(
                        "Without the receipt it cannot know whether $to is already admitting. If $to could not" +
                            " read the code, show it again. It is always the same one.",
                    )
                }
            }
            Status.ACTIVE -> {
                Body(ticketsOf(view.group()))
                if (receipt != null) {
                    Text("Now move the $label sign to this phone.", style = MaterialTheme.typography.titleLarge)
                }
                if (group !in state.movable) {
                    Body("This lane has been handed over as often as it can be. It stays on this phone.")
                }
            }
            Status.SENT_CONFIRMED -> Body(
                "Another phone has confirmed that it took this lane over. It never comes back to this one.",
                Colors.ink,
            )
        }
        if (receipt != null) {
            val from = nameOf(receipt.to())
            Body(receiptHint(view.status(), from), Colors.ink)
            CodeCard(receipt.envelope(), "Receipt for $label, for phone $from")
        }
    }
}

@Composable
fun AskScreen(state: StationState.Working, desk: Desk) {
    var group by remember { mutableStateOf<TicketGroup?>(null) }
    var source by remember { mutableStateOf<Int?>(null) }
    val chosen = group
    Page(
        if (chosen == null) "Which lane?" else "Who has ${nameOf(chosen)}?",
        { if (chosen == null) desk.back() else group = null }, nameOf(state.view.device()),
        actions = {
            val from = source
            if (chosen != null) {
                MainButton(
                    if (from == null) "Choose a phone" else "Ask phone ${nameOf(from)}",
                    enabled = from != null && !desk.isWorking,
                ) { if (from != null) desk.ask(chosen.index(), from) }
            }
        },
    ) {
        desk.refused?.let { Refusal(it) }
        if (chosen == null) {
            Body("Take the name from the lane's sign.")
            for (candidate in state.manifest.groups().filter { state.view.group(it.index()).isEmpty }) {
                Surface({ group = candidate; source = null }, color = Colors.page) {
                    Panel { LaneTitle(candidate) }
                }
            }
        } else {
            Body("Look at the letter on the phone that scans this lane now.")
            for (device in state.possibleSources(chosen.index())) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .selectable(source == device, role = Role.RadioButton) { source = device },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(source == device, onClick = null, Modifier.padding(8.dp))
                    Letter(nameOf(device), active = source == device)
                    Text(
                        if (device == chosen.owner()) "Had it at the start" else "Spare",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
fun ConfirmReleaseScreen(
    release: Release.Possible, state: StationState.Working, desk: Desk, onConfirm: (Release.Possible) -> Unit,
) {
    val label = nameOf(release.group)
    val to = nameOf(release.to)
    Page(
        "Give $label to $to?", desk::back,
        actions = {
            MainButton("Give $label to $to", enabled = !desk.isWorking, color = Colors.peach) { onConfirm(release) }
            OtherButton("Keep it here", enabled = !desk.isWorking) { desk.go(Place.Lane(release.group.index())) }
        },
    ) {
        desk.refused?.let { Refusal(it) }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Letter(nameOf(state.view.device()), active = false)
                Drawing(Shape.FORWARD, 28.dp, Colors.inkSoft)
                Letter(to)
            }
            Body("Check that the other phone shows the letter $to.", Colors.ink)
        }
        Panel {
            LaneTitle(release.group)
            Text(
                "${release.used} used, ${release.group.size() - release.used} left",
                style = MaterialTheme.typography.bodyLarge,
            )
            Body(
                when (release.movesLeft) {
                    0 -> "After this it cannot be handed over again."
                    1 -> "After this it can be handed over once more."
                    else -> "After this it can be handed over ${release.movesLeft} more times."
                },
            )
        }
        Panel(edge = Colors.peach) {
            Text("This cannot be undone", style = MaterialTheme.typography.titleLarge)
            Body("From then on this phone refuses every $label ticket, even if the handover goes wrong.", Colors.ink)
        }
    }
}

/** The camera for one kind of code. */
@Composable
fun ReadScreen(place: Place.Read, state: StationState.Working?, desk: Desk, phone: PhoneActions) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        val lane = place.group?.let { state?.view?.group(it)?.orElse(null) }
        val label = lane?.group()?.let(::nameOf).orEmpty()
        val (title, hint) = when (place.purpose) {
            Purpose.EVENT -> "Event code" to "Show the organizer's event code"
            Purpose.START -> "Opening code" to "Show the organizer's opening code"
            Purpose.REQUEST -> "Give $label away" to "Scan the spare's request"
            Purpose.GRANT -> "Take over $label" to
                "Scan the handover code of ${lane?.message(Message.Type.REQUEST)?.to()?.let(::nameOf).orEmpty()}"
            Purpose.RECEIPT -> "Receipt for $label" to
                "Scan the receipt of ${lane?.message(Message.Type.GRANT)?.to()?.let(::nameOf).orEmpty()}"
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(desk::back, Modifier.size(48.dp).semantics { contentDescription = "Back" }) {
                Drawing(Shape.BACK, 24.dp, Colors.ink)
            }
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        }
        CameraPanel(hint, desk, phone, Modifier.weight(1f))
        Column(
            Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val refused = desk.refused
            if (refused != null) {
                Refusal(refused)
                MainButton("Scan again", onClick = desk::nextTicket)
            } else if (place.purpose == Purpose.REQUEST) {
                Body("Nothing is given away yet. You confirm it on the next page.")
            }
        }
    }
