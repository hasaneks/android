package build.servera.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** A page that is read again when it is pulled down. What scrolls is inside; the mark comes out from under the bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshes(load: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    var pulls by remember { mutableStateOf(false) }
    val pull = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    PullToRefreshBox(pulls, {
        scope.launch {
            pulls = true
            try { load() } finally { pulls = false }
        }
    }, modifier.fillMaxSize().background(Inks.Bg.color), pull, indicator = {
        PullToRefreshDefaults.Indicator(pull, pulls, Modifier.align(Alignment.TopCenter).padding(top = LocalPageInsets.current.calculateTopPadding()), containerColor = Inks.Surface.color, color = Inks.Fg.color)
    }, content = content)
}
