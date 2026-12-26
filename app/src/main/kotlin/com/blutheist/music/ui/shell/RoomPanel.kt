package com.blutheist.music.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.ui.components.IconBtn
import com.blutheist.music.ui.theme.LocalColors

/**
 * `RoomPanel` of components/RoomPanel.tsx. With accounts switched off (ACCOUNTS_ENABLED=false) nobody can be signed in,
 * so only this view can be reached. The lobby and the in-room view come with lib/roomSync.ts (see HANDOFF).
 */
@Composable
fun RoomPanel(container: AppContainer, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                "Room",
                Modifier.weight(1f),
                style = TextStyle(color = c.inkHi, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
            )
            IconBtn("X", "Close room panel", { container.ui.closeRightPanel() })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.inkHi.copy(alpha = 0.08f)))
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BasicText(
                "Listen together",
                style = TextStyle(color = c.inkHi, fontSize = 17.sp, lineHeight = 25.5.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
            )
            BasicText(
                "Rooms let friends hear the same song at the same moment. They will arrive with accounts, which aren't switched on yet.",
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 21.125.sp),
            )
        }
    }
}
