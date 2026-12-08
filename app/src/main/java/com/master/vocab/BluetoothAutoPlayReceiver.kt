package com.master.vocab

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BluetoothAutoPlayReceiver : BroadcastReceiver() {

    companion object {
        private var lastTriggerTime = 0L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("VocabMasterStorage", Context.MODE_PRIVATE)
        val autoPlayEnabled = prefs.getBoolean("bt_auto_play", false)
        if (!autoPlayEnabled) return

        val action = intent.action ?: return
        val shouldStart = when (action) {
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                state == BluetoothProfile.STATE_CONNECTED
            }
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            else -> false
        }

        if (!shouldStart) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerTime < 3500L) return
        lastTriggerTime = now

        try {
            val svcIntent = Intent(context, VocabTtsService::class.java).apply {
                this.action = VocabTtsService.ACTION_AUTO_PLAY_BT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
        } catch (_: Exception) {
            // Android 12+ background start restriction fallback
        }
    }
}
