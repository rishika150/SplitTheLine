package splittheline.scanner.ui

import android.view.HapticFeedbackConstants
import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import splittheline.scanner.Desk
import splittheline.scanner.Place
import splittheline.scanner.Release
import splittheline.scanner.Station
import splittheline.scanner.StationState
import splittheline.core.scanner.Phase
import splittheline.scanner.text.nameOf

val LocalWindow = compositionLocalOf<Window?> { null }

/** What the screens need from the phone itself. */
class PhoneActions(
    /** Asks for the phone's own screen lock, and calls back only if it was opened. */
    val confirmPerson: (reason: String, then: () -> Unit) -> Unit,
    val hasScreenLock: Boolean,
    val mayUseCamera: Boolean,
    val askForCamera: () -> Unit,
    val openSecuritySettings: () -> Unit,
    /** Lets the person choose where a file goes. This works without any permission. */
    val saveFile: (name: String, content: ByteArray) -> Unit,
    val openFile: () -> Unit,
)

@Composable
fun Screens(station: Station, desk: Desk, phone: PhoneActions) = ScannerTheme {
    val state by station.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Colors.page)) {
        when (val now = state) {
            StationState.Starting -> Unit
            is StationState.Stopped -> StoppedScreen(now.problem)
            else -> when {
                !phone.hasScreenLock -> NoScreenLockScreen(phone.openSecuritySettings)
                desk.isLocked -> LockedScreen {
                    phone.confirmPerson("Unlock the scanner", desk::unlocked)
                }
                now is StationState.New -> SetupScreens(now, desk, phone)
                now is StationState.Working -> WorkingScreens(now, desk, phone)
            }
        }
    }
}

@Composable
private fun WorkingScreens(state: StationState.Working, desk: Desk, phone: PhoneActions) {
    BackHandler(desk.place != Place.Door) { desk.back() }
    val unchecked = state.uncheckedAdmission
    when (val place = desk.place) {
        is Place.Read -> ReadScreen(place, state, desk, phone)
        is Place.Lane -> LaneScreen(place.group, state, desk)
        is Place.ConfirmRelease -> ConfirmReleaseScreen(place.release, state, desk) { release: Release.Possible ->
            phone.confirmPerson("Give ${nameOf(release.group)} away") { desk.release(release) }
        }
        Place.Ask -> AskScreen(state, desk)
        Place.Lanes -> LanesScreen(state, desk)
        Place.ThisPhone -> ThisPhoneScreen(state, desk)
        Place.HandIn -> HandInScreen(state, desk, phone)
        Place.Finish -> FinishScreen(state, desk) { phone.confirmPerson("Finish the event", desk::finish) }
        is Place.ConfirmEvent, Place.Door -> when {
            state.view.phase() == Phase.READY -> JoinedScreen(state, desk)
            state.view.phase() == Phase.CLOSED -> FinishedScreen(state, desk, phone)
            unchecked != null -> RestartedScreen(unchecked, state, desk::admissionChecked)
            else -> DoorScreen(state, desk, phone)
        }
    }
}

internal fun android.view.View.signal(good: Boolean) {
    val effect = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
        if (good) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
    } else {
        if (good) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.LONG_PRESS
    }
    performHapticFeedback(effect)
}
