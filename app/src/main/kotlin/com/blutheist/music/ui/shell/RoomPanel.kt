package com.blutheist.music.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors

/**
 * `RoomPanel` of components/RoomPanel.tsx. With accounts switched off (ACCOUNTS_ENABLED=false) it shows "Coming soon"
 * (the user's choice: Room stays). The lobby and in-room view are added with Google sign-in and Firebase (see HANDOFF).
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
            Box(
                Modifier.size(48.dp).background(c.inkHi.copy(alpha = 0.06f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) { LucideIcon("Users", 24.dp, c.inkHi.copy(alpha = 0.7f)) }
            BasicText(
                "Listen together",
                style = TextStyle(color = c.inkHi, fontSize = 17.sp, lineHeight = 25.5.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
            )
            BasicText(
                "COMING SOON",
                Modifier.background(c.tint.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
                style = TextStyle(color = c.tint, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            )
            BasicText(
                "This feature isn't available yet. Soon you'll be able to listen together with friends, hearing the same song at the same moment.",
                style = TextStyle(color = c.inkDim, fontSize = 13.sp, lineHeight = 21.125.sp),
            )
        }
    }
}
