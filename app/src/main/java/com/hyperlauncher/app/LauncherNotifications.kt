package com.hyperlauncher.app

import android.app.Notification
import android.os.Process
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Liefert nur App-Zähler; Benachrichtigungstexte werden nicht ausgelesen. */
class LauncherNotifications : NotificationListenerService() {
    companion object {
        @Volatile
        var counts = "{}"
            private set
        val version = AtomicLong()
    }

    override fun onListenerConnected() = refresh()

    override fun onListenerDisconnected() = publish("{}")

    override fun onNotificationPosted(notification: StatusBarNotification) = refresh()

    override fun onNotificationRemoved(notification: StatusBarNotification) = refresh()

    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = refresh(rankingMap)

    private fun refresh(rankingMap: RankingMap? = currentRanking) {
        val active = try {
            activeNotifications.orEmpty()
        } catch (_: SecurityException) {
            emptyArray()
        }
        val users = getSystemService(UserManager::class.java)
        val current = Process.myUserHandle()
        val ranking = Ranking()
        val badges = mutableMapOf<String, Int>()
        for (entry in active) {
            if (entry.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (rankingMap?.getRanking(entry.key, ranking) == true && !ranking.canShowBadge()) continue
            val serial = if (entry.user == current) null else users.getSerialNumberForUser(entry.user)
            if (serial != null && serial < 0L) continue
            val key = if (serial == null) entry.packageName else "${entry.packageName}@$serial"
            badges[key] = (badges[key] ?: 0) + 1
        }
        publish(JSONObject(badges.toSortedMap()).toString())
    }

    private fun publish(snapshot: String) {
        if (counts == snapshot) return
        counts = snapshot
        version.incrementAndGet()
    }
}
