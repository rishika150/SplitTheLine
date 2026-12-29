package splittheline.scanner.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.scanner.Desk
import splittheline.scanner.Place
import splittheline.scanner.StationState
import splittheline.scanner.text.nameOf

/** Everything that this phone knows, for the organizer. Nothing leaves it by itself. */
@Composable
fun HandInScreen(state: StationState.Working, desk: Desk, phone: PhoneActions) = Page(
    "Hand in the evidence", desk::back, nameOf(state.view.device()),
    actions = { SaveButton(state, desk, phone) },
) {
    Handout(state, desk)
    Body("The organizer checks the signature. Handing it in again later is no problem, and changes nothing.")
}

/** Where the door was. This phone lets nobody in any more. */
@Composable
fun FinishedScreen(state: StationState.Working, desk: Desk, phone: PhoneActions) = Page(
    "Finished", null, nameOf(state.view.device()),
    actions = {
        SaveButton(state, desk, phone)
        OtherButton("About this phone") { desk.go(Place.ThisPhone) }
    },
) {
    Text("This phone has finished the event", style = MaterialTheme.typography.headlineSmall)
    Body("It lets nobody in any more. Now give its evidence to the organizer.", Colors.ink)
    Handout(state, desk)
    Body("Keep the app until the organizer says that everything has arrived.")
}

@Composable
private fun SaveButton(state: StationState.Working, desk: Desk, phone: PhoneActions) {
    val evidence = desk.evidence
    MainButton("Save it as a file", enabled = evidence != null) {
        if (evidence != null) {
            phone.saveFile("phone-${nameOf(state.view.device())}.evidence", evidence.file)
        }
    }
}

@Composable
private fun Handout(state: StationState.Working, desk: Desk) {
    LaunchedEffect(state.view.journalLength()) { desk.prepareEvidence() }
    val name = nameOf(state.view.device())
    when (desk.saved) {
        true -> Panel(edge = Colors.irisEdge) {
            Text("Saved", style = MaterialTheme.typography.titleLarge)
            Body("Bring the file to the organizer's computer, for example with a cable.")
        }
        false -> Refusal("The file was not saved. Try again, or choose another place.")
        null -> Unit
    }
    val evidence = desk.evidence
    if (evidence == null) {
        Body(if (desk.isWorking) "One moment." else "The evidence cannot be read or signed now. Try again.")
        return
    }
    Panel {
        Fact("Journal", "${evidence.entries} entries" + if (evidence.isFinal) ", signed to the end" else ", so far")
        Fact("Refused scans", "${evidence.refused}")
    }
    val code = evidence.code
    if (code != null) {
        Body("Hold this code in front of the organizer's camera, or save it as a file.", Colors.ink)
        CodeCard(code, "Evidence of phone $name", isDense = true)
    } else {
        Body("This is too much for one code. Save it as a file.", Colors.ink)
    }
}

@Composable
fun FinishScreen(state: StationState.Working, desk: Desk, onConfirm: () -> Unit) {
    val waiting = state.view.groups().filter { it.status() == Status.REQUESTED }.map { nameOf(it.group()) }
    val active = state.view.groups().filter { it.status() == Status.ACTIVE }.map { nameOf(it.group()) }
    Page(
        "Finish the event?", desk::back, nameOf(state.view.device()),
        actions = {
            if (waiting.isEmpty()) {
                MainButton("Finish the event", enabled = !desk.isWorking, color = Colors.peach, onClick = onConfirm)
                OtherButton("Not yet", enabled = !desk.isWorking, onClick = desk::back)
            } else {
                MainButton("Hand in what there is") { desk.go(Place.HandIn) }
            }
        },
    ) {
        desk.refused?.let { Refusal(it) }
        if (waiting.isNotEmpty()) {
            Panel(edge = Colors.peach) {
                Text("It still waits for ${waiting.joinToString(" and ")}", style = MaterialTheme.typography.titleLarge)
                Body(
                    "A handover code may be on its way, and only this phone could use it. So it cannot finish." +
                        " Scan the code if there is one.",
                    Colors.ink,
                )
            }
            Body("If the lane has ended elsewhere, hand in what this phone has. The organizer can see that it waits.")
        } else {
            Panel(edge = Colors.peach) {
                Text("This cannot be undone", style = MaterialTheme.typography.titleLarge)
                Body(
                    "This phone will let nobody in any more" +
                        if (active.isEmpty()) "." else ", and ${active.joinToString(" and ")} ends here.",
                    Colors.ink,
                )
            }
            Body("Only do it when the doors are closed. A lane that somebody else still needs has to be handed over first.")
            Body("The phone then signs the end of its journal, so that the organizer can tell that nothing is missing.")
        }
    }
}
