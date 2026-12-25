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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text

/**
 * Compact Return/Reset bar positioned low near the viewer's feet inside the entered spatial world.
 * Stays quietly dimmed while looking ahead and comes to full strength when the viewer looks down (IW-64 Step 9).
 */
@Composable
internal fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
    strength: Float = 1f,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(strength.coerceIn(0.25f, 1f))
            .background(PaperSheetStyle.PaperWarmFallback)
            .border(1.2.dp, PaperSheetStyle.ControlsBorder)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onReturn,
                size = ButtonDefaults.buttonSize(width = 152.dp, height = 46.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.InkPrimary,
                    contentColor = PaperSheetStyle.PaperWarmFallback,
                ),
            ) {
                Text(
                    text = UiText.BACK,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Button(
                onClick = onReset,
                size = ButtonDefaults.buttonSize(width = 152.dp, height = 46.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) {
                Text(
                    text = UiText.NEW_DRAWING,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
