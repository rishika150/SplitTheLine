package splittheline.scanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import splittheline.core.scanner.LocalSnapshot.GroupView
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.scanner.Desk
import splittheline.scanner.Place
import splittheline.scanner.StationState
import splittheline.scanner.camera.CameraView
import splittheline.scanner.text.Instruction
import splittheline.scanner.text.Kind
import splittheline.scanner.text.nameOf
import splittheline.scanner.text.roleOf

/** One ticket, one instruction. The camera goes on under the answer to notice that the ticket is gone. */
@Composable
fun DoorScreen(state: StationState.Working, desk: Desk, phone: PhoneActions) =
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(state) { desk.go(Place.ThisPhone) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Lanes(state.view.groups()) { desk.go(Place.Lane(it.group().index())) }
                CameraPanel(
                    if (desk.takeCodeAway) "Take the last code away" else "Show a ticket",
                    desk, phone, Modifier.weight(1f),
                )
                Column(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                    OtherButton("Lanes and handover") { desk.go(Place.Lanes) }
                }
            }
            desk.answer?.let { Answer(it, desk::nextTicket) }
        }
    }

@Composable
private fun TopBar(state: StationState.Working, onPhone: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    val name = nameOf(state.view.device())
    Letter(name)
    Column(Modifier.weight(1f)) {
        Text(
            "${roleOf(state.manifest, state.view.device())} $name", style = MaterialTheme.typography.titleLarge,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Drawing(Shape.OFFLINE, 15.dp, Colors.inkSoft)
            Text("Works offline", style = MaterialTheme.typography.bodySmall, color = Colors.inkSoft)
        }
    }
    IconButton(onPhone, Modifier.size(48.dp).semantics { contentDescription = "About this phone" }) {
        Drawing(Shape.PHONE, 26.dp, Colors.inkSoft)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lanes(groups: List<GroupView>, onLane: (GroupView) -> Unit) = FlowRow(
    Modifier.fillMaxWidth().padding(bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (groups.isEmpty()) {
        Text(
            "No lane yet. This phone sends every ticket to its sign.",
            style = MaterialTheme.typography.bodySmall, color = Colors.inkSoft,
        )
    }
    for (view in groups) {
        val active = view.status() == Status.ACTIVE
        androidx.compose.material3.Surface(
            onClick = { onLane(view) }, shape = CircleShape, color = Colors.surface,
            border = androidx.compose.foundation.BorderStroke(
                1.dp, if (active) Colors.irisEdge else Colors.line,
            ),
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (active) LaneMark() else Drawing(Shape.LOCK, 15.dp, Colors.peach)
                Text(nameOf(view.group()), style = MaterialTheme.typography.labelMedium)
                Text(
                    when (view.status()) {
                        Status.ACTIVE -> "${view.used().get().count()} used"
                        Status.REQUESTED -> "not here yet"
                        Status.SENT_UNCONFIRMED -> "no receipt"
                        Status.SENT_CONFIRMED -> "given away"
                    },
                    style = MaterialTheme.typography.bodySmall, color = Colors.inkSoft,
                )
            }
        }
    }
}

/** The camera, or why there is none. */
@Composable
fun CameraPanel(hint: String, desk: Desk, phone: PhoneActions, modifier: Modifier = Modifier) {
    var unavailable by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().clip(panel).background(Colors.surface).border(1.dp, Colors.irisEdge, panel),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when {
                !phone.mayUseCamera -> Column(
                    Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Body("Tickets are read with the camera. Pictures are never stored, and never leave this phone.")
                    MainButton("Allow the camera", onClick = phone.askForCamera)
                }
                unavailable -> Box(Modifier.padding(24.dp)) {
                    Body(
                        "The camera cannot be used. Close other apps that use it, then open this one again.",
                        Colors.peach,
                    )
                }
                else -> CameraView(desk::onPicture, { unavailable = true }, Modifier.fillMaxSize())
            }
        }
        if (phone.mayUseCamera && !unavailable) {
            Text(
                if (desk.isWorking) "Checking" else hint,
                Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun Answer(answer: Instruction, onNext: () -> Unit) {
    val view = LocalView.current
    LaunchedEffect(answer) { view.signal(answer.kind == Kind.ADMIT) }
    val stop = answer.kind == Kind.STOP
    Column(
        Modifier.fillMaxSize().background(colorOf(answer.kind))
            .then(if (stop) Modifier.border(12.dp, androidx.compose.ui.graphics.Color(0xFFB3132B)) else Modifier)
            .padding(24.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Drawing(shapeOf(answer.kind), 132.dp, Colors.dark)
            Spacer(Modifier.height(20.dp))
            Text(
                answer.headline, color = Colors.dark, textAlign = TextAlign.Center, maxLines = 2,
                style = MaterialTheme.typography.displayMedium,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 60.sp),
            )
            answer.ticket?.let {
                Text(
                    "$it", color = Colors.dark, maxLines = 1,
                    style = if (answer.kind == Kind.ADMIT) {
                        MaterialTheme.typography.displayLarge
                    } else {
                        MaterialTheme.typography.displaySmall
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                answer.detail, color = Colors.dark, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        androidx.compose.material3.Button(
            onNext, Modifier.fillMaxWidth().height(64.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = Colors.dark, contentColor = Colors.ink,
            ),
        ) {
            Text(if (stop) "I understand" else "Next ticket", style = MaterialTheme.typography.labelLarge)
        }
    }
}
