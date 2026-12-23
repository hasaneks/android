package build.servera.app.frame

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.util.UUID

/**
 * Where the cards of a page are right now, for the page that comes closer out of one of them (docs/design.md,
 * "Coming closer") and goes back into it.
 */
class Cards {
    private val places = HashMap<Any, Rect>()
    /** Asked for a card that is not marked on its own: the map knows where all of its are. */
    private var finder: Pair<Any, (Any) -> Rect?>? = null

    fun put(id: Any, at: Rect) { places[id] = at }
    fun drop(id: Any) { places -= id }
    fun find(owner: Any, how: (Any) -> Rect?) { finder = owner to how }
    /** One map may be there before the other has left. */
    fun stopFinding(owner: Any) { if (finder?.first === owner) finder = null }

    /** The point a page grows out of, in a window of `size`. The last place of a card is kept: its page goes back there. */
    fun origin(id: Any?, size: Size): TransformOrigin {
        val rect = id?.let { finder?.second?.invoke(it) ?: places[it] } ?: return TransformOrigin.Center
        if (size.width <= 0 || size.height <= 0) return TransformOrigin.Center
        val at: Offset = rect.center
        return TransformOrigin((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f))
    }

    companion object {
        fun project(id: UUID): Any = "project:$id"
        fun service(id: UUID): Any = "service:$id"
        fun volume(id: UUID): Any = "volume:$id"
    }
}

val LocalCards = compositionLocalOf<Cards?> { null }

/** This card is what its page grows out of and goes back into: name it with `Cards.project(id)` and the like. */
@Composable
fun Modifier.card(id: Any): Modifier {
    val cards = LocalCards.current ?: return this
    return onGloballyPositioned { if (it.isAttached) cards.put(id, it.boundsInWindow()) }
}

/** A map says where its cards are for as long as it shows. */
@Composable
fun FindsCards(how: (Any) -> Rect?) {
    val cards = LocalCards.current ?: return
    val owner = remember { Any() }
    DisposableEffect(cards, how) { cards.find(owner, how); onDispose { cards.stopFinding(owner) } }
}
