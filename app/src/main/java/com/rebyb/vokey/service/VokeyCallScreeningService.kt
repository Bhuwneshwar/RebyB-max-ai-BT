package com.rebyb.vokey.service

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.core.content.ContextCompat
import com.rebyb.vokey.RebyBVokeyApp

/**
 * Screens incoming calls when the user grants ROLE_CALL_SCREENING.
 * Only activates when a Bluetooth headphone is connected: silences the ringtone
 * within Android's screening window and asks VoiceAssistantService to announce
 * the caller name on Bluetooth and listen for an answer/reject voice decision.
 */
class VokeyCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val isIncoming = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            callDetails.callDirection == Call.Details.DIRECTION_INCOMING
        } else {
            true
        }

        if (!isIncoming) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val app = application as? RebyBVokeyApp
        if (app == null) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val settings = app.settingsManager.settings.value
        val btStatus = app.bluetoothAudioManager.refreshStatus()
        val btHeadsetConnected = btStatus.isConnected && btStatus.hasBluetoothSpeaker

        // Requirement: only activate when Bluetooth headphone is connected
        if (!settings.enableCallAnnouncer || !btHeadsetConnected) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val response = CallResponse.Builder()
            .setSilenceCall(settings.silenceRingtoneOnCallAnnounce)
            .build()
        respondToCall(callDetails, response)

        val phoneNumber = callDetails.handle?.schemeSpecificPart.orEmpty()
        val contactName = app.contactsHelper.lookupContactNameByNumber(phoneNumber)
        val fallbackName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            callDetails.callerDisplayName
        } else {
            null
        }
        val spokenCaller = app.contactsHelper.formatCallerForSpeech(
            contactName = contactName,
            fallbackDisplay = fallbackName,
            rawNumber = phoneNumber
        )

        val announceIntent = VoiceAssistantService.incomingCallIntent(
            context = this,
            callerName = spokenCaller,
            callerNumber = phoneNumber
        )

        runCatching {
            ContextCompat.startForegroundService(this, announceIntent)
        }
    }
}
