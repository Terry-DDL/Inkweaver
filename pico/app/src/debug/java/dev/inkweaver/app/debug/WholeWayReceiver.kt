package dev.inkweaver.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.inkweaver.app.content.WholeWayHook

/** Debug-only broadcast receiver that forwards whole-way commands to `HomeStage` (IW-41). */
class WholeWayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd")?.lowercase() ?: return
        val ok = WholeWayHook.commands.tryEmit(cmd)
        Log.i("InkweaverFreeInk", "ww_cmd=$cmd ok=$ok")
    }
}
