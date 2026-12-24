package build.servera.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.offset

/** Takes more width than it is given, on both sides, without anything beside it moving. */
fun Modifier.layoutWider(by: Dp): Modifier = layout { measurable, constraints ->
    val more = by.roundToPx()
    val placed = measurable.measure(constraints.offset(horizontal = 2 * more))
    layout((placed.width - 2 * more).coerceAtLeast(0), placed.height) { placed.place(-more, 0) }
}
