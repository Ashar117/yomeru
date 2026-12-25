package eu.kanade.tachiyomi.data.updater

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notify
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.release.model.Release
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR

class AppUpdateNotifier(private val context: Context) {

    /** Android can block the app, the group and the channel, and doesn't say a word about it when we notify. */
    fun isAllowed(): Boolean {
        val manager = NotificationManagerCompat.from(context)
        val channel = manager.getNotificationChannelCompat(Notifications.CHANNEL_APP_UPDATE) ?: return false
        return manager.areNotificationsEnabled() &&
            channel.importance != NotificationManagerCompat.IMPORTANCE_NONE &&
            channel.group?.let(manager::getNotificationChannelGroupCompat)?.isBlocked != true
    }

    fun show(release: Release) {
        context.notify(Notifications.ID_APP_UPDATE_OUT, Notifications.CHANNEL_APP_UPDATE) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(context.stringResource(TDMR.strings.update_is_out, release.version))
            setContentText(release.info)
            setStyle(NotificationCompat.BigTextStyle().bigText(release.info))
            setContentIntent(NotificationHandler.openAppUpdatePendingActivity(context))
            setAutoCancel(true)
            addAction(
                0,
                context.stringResource(MR.strings.ext_update),
                NotificationReceiver.downloadAppUpdatePendingBroadcast(context, release.downloadLink),
            )
            addAction(
                0,
                context.stringResource(TDMR.strings.update_later),
                NotificationReceiver.remindLaterOfAppUpdatePendingBroadcast(context),
            )
            addAction(
                0,
                context.stringResource(TDMR.strings.update_skip),
                NotificationReceiver.skipAppUpdatePendingBroadcast(context, release.version),
            )
        }
    }
}
