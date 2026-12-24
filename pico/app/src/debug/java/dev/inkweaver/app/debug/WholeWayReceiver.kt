package dev.inkweaver.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.inkweaver.app.content.DebugWholeWay

/** Debug-only broadcast receiver that forwards whole-way commands to `DebugWholeWay` (IW-41 R1). */
class WholeWayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd")?.lowercase() ?: return
        val ok = DebugWholeWay.commands.tryEmit(cmd)
        Log.i("InkweaverFreeInk", "ww_cmd=$cmd ok=$ok")
    }
}
