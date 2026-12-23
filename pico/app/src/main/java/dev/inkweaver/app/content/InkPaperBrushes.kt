package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import dev.inkweaver.app.R

private fun buildTiledShaderBrush(bitmap: Bitmap, scale: Float): ShaderBrush =
    ShaderBrush(
        BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale) })
        },
    )

/** Decodes the paper and ink textures once for as long as the stage lives. */
@Composable
internal fun rememberInkPaperBrushes(): InkPaperBrushes {
    val context = LocalContext.current
    return remember(context) {
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val xuan = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts))
        val sumi = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_sumi, opts))
        InkPaperBrushes(
            xuanBrush = buildTiledShaderBrush(xuan, PaperSheetStyle.XUAN_SHADER_SCALE),
            sumiBrush = buildTiledShaderBrush(sumi, PaperSheetStyle.SUMI_SHADER_SCALE),
            vignetteBrush = Brush.radialGradient(
                0.0f to Color.Transparent, 0.72f to Color(0x045A4832), 1.0f to Color(0x1452412C),
            ),
        )
    }
}
