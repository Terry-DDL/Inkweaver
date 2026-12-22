package dev.inkweaver.app.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text

/**
 * Opaque rectangular Return/Reset bar shown inside the entered spatial world.
 * Fills the full `AttachmentPanelComponent` corner-to-corner so room pixels never show through.
 */
@Composable
internal fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperSheetStyle.PaperWarmFallback)
            .border(1.5.dp, PaperSheetStyle.ControlsBorder)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onReturn,
                size = ButtonDefaults.buttonSize(width = 200.dp, height = 58.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.InkPrimary,
                    contentColor = PaperSheetStyle.PaperWarmFallback,
                ),
            ) {
                Text(
                    text = "Return",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Button(
                onClick = onReset,
                size = ButtonDefaults.buttonSize(width = 148.dp, height = 58.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) {
                Text(
                    text = "Reset",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
