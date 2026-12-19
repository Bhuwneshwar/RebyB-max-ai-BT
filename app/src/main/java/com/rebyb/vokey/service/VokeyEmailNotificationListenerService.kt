package com.rebyb.vokey.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.rebyb.vokey.ai.EmailHelpers
import com.rebyb.vokey.ai.EmailNotificationStore

/**
 * Listens for incoming email notifications (Gmail, Outlook, Yahoo, K-9, etc.)
 * and caches the latest email summary locally for RebyB Vokey's get_latest_email tool.
 */
class VokeyEmailNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val pkg = sbn.packageName.orEmpty()
        if (!EmailHelpers.isEmailNotification(pkg, notification.category)) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val body = bigText.ifEmpty { shortText }

        if (title.isEmpty() && body.isEmpty()) return

        EmailNotificationStore.saveLatestEmailNotification(
            context = applicationContext,
            from = title.ifEmpty { pkg },
            subjectOrPreview = body.ifEmpty { title },
            packageName = pkg,
            timestampMs = sbn.postTime
        )
    }
}
