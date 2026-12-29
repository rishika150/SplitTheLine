package splittheline.scanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import splittheline.core.Fingerprint
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.Phase
import splittheline.scanner.Desk
import splittheline.scanner.Offer
import splittheline.scanner.Place
import splittheline.scanner.Problem
import splittheline.scanner.Purpose
import splittheline.scanner.StationState
import splittheline.scanner.keys.DeviceKey
import splittheline.scanner.text.describe
import splittheline.scanner.text.nameOf
import splittheline.scanner.text.roleOf

@Composable
fun SetupScreens(state: StationState.New, desk: Desk, phone: PhoneActions) {
    BackHandler(desk.place != Place.Door) { desk.back() }
    when (val place = desk.place) {
        is Place.Read -> ReadScreen(place, null, desk, phone)
        is Place.ConfirmEvent -> ConfirmEventScreen(place.event, desk)
        else -> Page(
            "Set up this phone", null,
            actions = {
                MainButton("Scan the event code") { desk.go(Place.Read(Purpose.EVENT)) }
                OtherButton("Open an event file", onClick = phone.openFile)
            },
        ) {
            desk.refused?.let { Refusal(it) }
            Body("1. Show this code to the organizer. It holds this phone's public key and no secret.")
            CodeCard(state.code, "Code of this phone for the organizer")
            Panel {
                Body("Both of you should see the same numbers:")
                Numbers(state.fingerprint)
            }
            Body("2. Then scan the event code that the organizer shows you.")
        }
    }
}

@Composable
private fun Numbers(fingerprint: String) =
    Text(fingerprint, style = MaterialTheme.typography.headlineSmall, color = Colors.iris)

@Composable
private fun ConfirmEventScreen(event: Offer.Event, desk: Desk) {
    val name = nameOf(event.device)
    Page(
        "Is this your event?", desk::back,
        actions = {
            MainButton("The numbers are the same", enabled = !desk.isWorking) { desk.join(event) }
            OtherButton("They are different", enabled = !desk.isWorking, onClick = desk::back)
        },
    ) {
        Panel(edge = Colors.irisEdge) {
            Body("Compare with the organizer:")
            Numbers(Fingerprint.of(event.manifest))
        }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Letter(name)
                Text("${roleOf(event.manifest, event.device)} $name", style = MaterialTheme.typography.headlineSmall)
            }
            val lanes = event.manifest.groups().filter { it.owner() == event.device }.map(::nameOf)
            Body(
                if (lanes.isEmpty()) {
                    "This phone starts without a lane. It can take one over."
                } else {
                    "This phone starts with ${lanes.joinToString(" and ")}."
                },
            )
            Body("${event.manifest.ticketCount()} tickets in ${event.manifest.groups().size} lanes")
        }
        Body("A phone joins one event only, and cannot be moved to another.")
    }
}

/** Joined, but not opened. */
@Composable
fun JoinedScreen(state: StationState.Working, desk: Desk) {
    val name = nameOf(state.view.device())
    LaunchedEffect(Unit) { desk.prepareEvidence() }
    Page(
        "Ready", null,
        actions = {
            MainButton("Scan the opening code") { desk.go(Place.Read(Purpose.START)) }
            OtherButton("About this phone") { desk.go(Place.ThisPhone) }
        },
    ) {
        desk.refused?.let { Refusal(it) }
        Panel(edge = Colors.irisEdge) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Letter(name)
                Text(
                    "${roleOf(state.manifest, state.view.device())} $name",
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            Body("Joined the event. It admits nobody until you scan the organizer's opening code.")
        }
        desk.evidence?.code?.let {
            Body("Show this to the organizer. It proves that this phone is ready.", Colors.ink)
            CodeCard(it, "Proof that phone $name is ready", isDense = true)
        }
    }
}

/** A green screen may have come up just before the phone went dark, or it may not. */
@Composable
fun RestartedScreen(ticket: Long, state: StationState.Working, onChecked: () -> Unit) = Page(
    "Restarted", null,
    actions = { MainButton("Checked with the supervisor", onClick = onChecked) },
) {
    Panel(edge = Colors.peach) {
        Body("The last ticket this phone admitted")
        Text("$ticket", style = MaterialTheme.typography.displayLarge)
        Text(nameOf(state.manifest.groupOfTicket(ticket)), style = MaterialTheme.typography.titleLarge)
    }
    Body(
        "It is saved as used and will not be admitted again. Nobody can tell whether the green screen was" +
            " seen before the restart. If that person is still outside, your supervisor decides.",
        Colors.ink,
    )
    Body("Everything else was read back from this phone's records, and they add up.")
}

@Composable
fun StoppedScreen(problem: Problem) = Page("Stop scanning", null) {
    Panel(edge = Colors.berry) {
        Drawing(Shape.STOP, 72.dp, Colors.berry)
        Text("Do not admit anybody with this phone", style = MaterialTheme.typography.headlineSmall)
        Body(describe(problem), Colors.ink)
    }
    Body(
        "Call your supervisor. Keep the phone switched on, and do not remove the app. Other phones go on with" +
            " their own lanes.",
    )
}

@Composable
fun NoScreenLockScreen(openSettings: () -> Unit) = Page(
    "Set a screen lock", null,
    actions = { MainButton("Open the settings", onClick = openSettings) },
) {
    Body(
        "Anybody who picks up this phone could admit people or give a lane away. Set a PIN, a pattern or a" +
            " password first, then come back.",
        Colors.ink,
    )
}

@Composable
fun LockedScreen(onUnlock: () -> Unit) = Page(
    "Locked", null, actions = { MainButton("Unlock", onClick = onUnlock) },
) {
    Drawing(Shape.LOCK, 72.dp, Colors.iris)
    Body("Nobody has used the scanner for two minutes. Its lanes are still where they were.", Colors.ink)
}

@Composable
fun ThisPhoneScreen(state: StationState.Working, desk: Desk) = Page(
    "This phone", desk::back,
    actions = {
        MainButton("Hand in the evidence") { desk.go(Place.HandIn) }
        if (state.view.phase() == Phase.OPEN) {
            OtherButton("Finish the event") { desk.go(Place.Finish) }
        }
    },
) {
    val view: LocalSnapshot = state.view
    Panel {
        Fact("Phone", "${roleOf(state.manifest, view.device())} ${nameOf(view.device())}")
        Fact("Event", Fingerprint.of(state.manifest))
        Fact("Last admitted", view.lastAdmission().map { "Ticket $it" }.orElse("Nobody yet"))
        Fact("Records", "${view.journalLength()} entries, saved on this phone")
    }
    Panel {
        Fact("Network", "None. This app has no permission to use one. Evidence leaves the phone only as a code or a file.")
        Fact("Key", state.key.fingerprint)
        Fact(
            "Key is kept in",
            when (state.key.protection) {
                DeviceKey.Protection.HARDWARE -> "Secure hardware"
                DeviceKey.Protection.SOFTWARE -> "Android's keystore, without secure hardware"
            },
        )
    }
}

@Composable
fun Fact(name: String, value: String) {
    Text(name, style = MaterialTheme.typography.bodySmall, color = Colors.inkSoft)
    Text(value, style = MaterialTheme.typography.bodyLarge)
}
