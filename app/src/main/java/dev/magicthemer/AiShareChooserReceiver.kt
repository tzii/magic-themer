package dev.magicthemer

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Receives the system share chooser callback after the user picks a target app for a batch AI grid prompt,
 * arming automatic grid slicing only when a real external target was chosen (surviving config changes and process death).
 */
class AiShareChooserReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chosen = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT)
        }
        if (chosen?.packageName == context.packageName) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PENDING_AI_BATCH_SHARE, false)) return
        if (prefs.getString(KEY_LAST_AI_BATCH, null).isNullOrBlank()) {
            prefs.edit().putBoolean(KEY_PENDING_AI_BATCH_SHARE, false).apply()
            return
        }
        prefs.edit()
            .putBoolean(KEY_AI_BATCH_SHARE_CHOSEN, true)
            .putBoolean(KEY_PENDING_AI_BATCH_SHARE, false)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "builder"
        const val KEY_LAST_AI_BATCH = "lastAiBatch"
        /** Written only here, so the activity's own saves behind the share sheet can't undo it. */
        const val KEY_AI_BATCH_SHARE_CHOSEN = "aiBatchShareChosen"
        const val KEY_PENDING_AI_BATCH_SHARE = "pendingAiBatchShare"
        const val AI_SHARE_MODE_BATCH = "batch"
    }
}
