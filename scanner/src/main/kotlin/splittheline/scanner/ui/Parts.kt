package splittheline.scanner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import splittheline.core.Bytes
import splittheline.qr.QrSymbol

val panel = RoundedCornerShape(18.dp)
private val control = RoundedCornerShape(12.dp)

/**
 * A page with a way back, content that scrolls, and its actions always in the same place below.
 *
 * @param letter this phone's own, wherever the other volunteer has to check it
 */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    letter: String? = null,
    actions: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) {
            IconButton(onBack, Modifier.size(48.dp).semantics { contentDescription = "Back" }) {
                Drawing(Shape.BACK, 24.dp, Colors.ink)
            }
        }
        Text(
            title, Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
        )
        letter?.let { Letter(it) }
    }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
    Column(
        Modifier.padding(top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = actions,
    )
}

@Composable
fun MainButton(text: String, enabled: Boolean = true, color: Color = Colors.iris, onClick: () -> Unit) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), enabled, control,
    ButtonDefaults.buttonColors(containerColor = color, contentColor = Colors.dark),
) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }

@Composable
fun OtherButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(
    onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, control,
    ButtonDefaults.outlinedButtonColors(contentColor = Colors.ink),
    border = BorderStroke(1.dp, Colors.lineControl),
) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }

@Composable
fun Panel(
    modifier: Modifier = Modifier, edge: Color = Colors.line, fill: Color = Colors.surface,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.fillMaxWidth().clip(panel).background(fill).border(1.dp, edge, panel).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
    content = content,
)

@Composable
fun Body(text: String, color: Color = Colors.inkSoft) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

/** Something that was not accepted. Screen readers say it at once. */
@Composable
fun Refusal(text: String) = Panel(
    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
    edge = Colors.peach,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Drawing(Shape.QUESTION, 28.dp, Colors.peach)
        Column {
            Text("Not accepted", style = MaterialTheme.typography.titleLarge)
            Body(text)
        }
    }
}

@Composable
fun Letter(name: String, active: Boolean = true) = Box(
    Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
        .background(if (active) Colors.irisWash else Colors.raised)
        .border(1.dp, if (active) Colors.irisEdge else Colors.line, RoundedCornerShape(14.dp)),
    Alignment.Center,
) {
    Text(name, style = MaterialTheme.typography.headlineMedium, color = if (active) Colors.iris else Colors.ink)
}

/** The square that marks a lane, as on its sign. */
@Composable
fun LaneMark() = Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(Colors.group))

/**
 * Signed bytes for the other phone's camera. Every module has the same whole number of pixels, because
 * uneven ones are hard to read. The screen is as bright as it can be while a code is shown.
 *
 * @param isDense for what the organizer's camera reads at leisure. It holds more, and forgives less.
 */
@Composable
fun CodeCard(code: Bytes, description: String, isDense: Boolean = false) {
    val symbol = remember(code) {
        if (isDense) QrSymbol.ofEvent(code.toByteArray()) else QrSymbol.of(code.toByteArray())
    }
    val modules = symbol.size() + 2 * QrSymbol.QUIET_ZONE
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(panel).background(Color.White),
        Alignment.Center,
    ) {
        val density = LocalDensity.current
        val module = with(density) { (maxWidth.toPx() / modules).toInt().coerceAtLeast(1) }
        val side = with(density) { (module * modules).toDp() }
        Canvas(Modifier.size(side).semantics { contentDescription = description }) {
            for (row in 0 until symbol.size()) {
                for (column in 0 until symbol.size()) {
                    if (symbol.isDark(column, row)) {
                        drawRect(
                            Color.Black,
                            Offset(
                                ((column + QrSymbol.QUIET_ZONE) * module).toFloat(),
                                ((row + QrSymbol.QUIET_ZONE) * module).toFloat(),
                            ),
                            Size(module.toFloat(), module.toFloat()),
                        )
                    }
                }
            }
        }
    }
    val window = LocalWindow.current
    DisposableEffect(window) {
        val attributes = window?.attributes
        val earlier = attributes?.screenBrightness
        window?.attributes = attributes?.apply { screenBrightness = 1f }
        onDispose {
            window?.attributes = window.attributes.apply { screenBrightness = earlier ?: -1f }
        }
    }
}
