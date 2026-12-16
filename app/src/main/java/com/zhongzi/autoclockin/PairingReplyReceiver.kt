package com.zhongzi.autoclockin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.RemoteInput

class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REPLY_CODE) return
        val results = RemoteInput.getResultsFromIntent(intent)
        val code = results?.getCharSequence(WirelessPairingService.KEY_PAIRING_CODE)?.toString()?.trim() ?: ""
        val port = intent.getIntExtra(WirelessPairingService.EXTRA_PAIRING_PORT, -1)

        val svcIntent = Intent(context, WirelessPairingService::class.java).apply {
            action = WirelessPairingService.ACTION_SUBMIT_CODE
            putExtra(WirelessPairingService.EXTRA_PAIRING_PORT, port)
            putExtra(WirelessPairingService.EXTRA_PAIRING_CODE, code)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svcIntent)
        } else {
            context.startService(svcIntent)
        }
    }

    companion object {
        const val ACTION_REPLY_CODE = "com.zhongzi.autoclockin.ACTION_REPLY_PAIRING_CODE"
    }
}
