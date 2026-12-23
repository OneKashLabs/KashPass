package org.onekash.kashpass.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import org.onekash.kashpass.R

/** Shows the chevron of a row that opens in place: down when closed, up when [open]. */
@Composable
internal fun ExpandIcon(open: Boolean) {
    // The icon is mirrored in right-to-left layouts, so it turns the other way there.
    val down = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -90f else 90f
    val turn by animateFloatAsState(if (open) -down else down, tween(200), label = "chevron")
    Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.rotate(turn))
}
