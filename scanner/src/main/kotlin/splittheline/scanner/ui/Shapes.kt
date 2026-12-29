package splittheline.scanner.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import splittheline.scanner.text.Kind

/** Line drawings on a grid of 20. Each stands next to words that say the same. */
enum class Shape(internal val path: String) {
    CHECK("M10 2a8 8 0 1 0 .01 0M6 10l3 3 5-6"),
    CROSS("M10 2a8 8 0 1 0 .01 0M7 7l6 6M13 7l-6 6"),
    /** A signpost. */
    SIGN("M10 18V2M10 4h5.500l2.500 2.750-2.500 2.750H4V4h6"),
    QUESTION("M10 1.500l8.500 8.500-8.500 8.500L1.500 10zM8 8a2 2 0 1 1 2.600 1.900c-.4.2-.6.5-.6 1.100M10 13.500v.1"),
    /** The outline of a stop sign with a bar. */
    STOP("M6.700 2h6.600L18 6.700v6.600L13.300 18H6.700L2 13.300V6.700zM6.500 10h7"),
    BACK("M17 10H4M9 5l-5 5 5 5"),
    FORWARD("M3 10h13M11 5l5 5-5 5"),
    LOCK("M4 8h12v10H4zM6 8V6a4 4 0 0 1 8 0v2"),
    PHONE("M6 1.500h8v17H6zM9 15.500h2"),
    OFFLINE("M2.500 2.500l15 15M2 8q1.400-1.300 3.200-2.100M8.500 4.800Q14 4.200 18 8M5 11.300q1.600-1.400 3.700-1.700M12 9.900q1.600.5 3 1.500M8.200 14.500q1.800-1.200 3.600 0"),
}

fun shapeOf(kind: Kind): Shape = when (kind) {
    Kind.ADMIT -> Shape.CHECK
    Kind.USED -> Shape.CROSS
    Kind.ELSEWHERE -> Shape.SIGN
    Kind.UNVERIFIED -> Shape.QUESTION
    Kind.STOP -> Shape.STOP
}

fun colorOf(kind: Kind): Color = when (kind) {
    Kind.ADMIT -> Colors.admitted
    Kind.USED -> Colors.berry
    Kind.ELSEWHERE -> Colors.group
    Kind.UNVERIFIED -> Colors.peach
    Kind.STOP -> Colors.ink
}

@Composable
fun Drawing(shape: Shape, size: Dp, color: Color, modifier: Modifier = Modifier) {
    val path = remember(shape) { PathParser().parsePathString(shape.path).toPath() }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 20f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(
                path, color, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
