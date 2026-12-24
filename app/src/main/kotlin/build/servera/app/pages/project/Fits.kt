package build.servera.app.pages.project

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout

/** The first of these that fits on the line as it wants to be; the last where none does. The others are not there for anyone. */
@Composable
fun FirstThatFits(modifier: Modifier = Modifier, vararg choices: @Composable () -> Unit) = Layout(choices.toList(), modifier) { all, room ->
    val index = all.indices.firstOrNull { i -> all[i].all { it.maxIntrinsicWidth(room.maxHeight) <= room.maxWidth } } ?: all.lastIndex
    val shown = all[index].map { it.measure(room.copy(minHeight = 0)) }
    layout(shown.maxOf { it.width }, maxOf(shown.maxOf { it.height }, room.minHeight)) { shown.forEach { it.placeRelative(0, 0) } }
}
