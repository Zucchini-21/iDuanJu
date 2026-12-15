@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.download

import android.app.Notification
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import app.iduanju.R

/**
 * 整部下载的前台服务：Media3 [DownloadService] 自带机制，通知栏显示总进度，
 * 下载在 App 退到后台后继续。无 WorkManager 依赖，[getScheduler] 返回 null
 * （进程被杀后靠 DownloadManager 持久化状态，下次打开 App/入队时自动续传）。
 */
class EpisodeDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_channel_description,
) {
    private val notificationHelper by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun getDownloadManager(): DownloadManager = EpisodeDownloads.manager(this)

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        notificationHelper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            null,
            downloads,
            notMetRequirements,
        )

    override fun onDownloadChanged(download: Download, finalException: Exception?) {
        val entry = EpisodeDownloads.entry(download.request.id)
        val label = entry?.let { "${it.title} 第${it.ep}集" } ?: "剧集"
        when (download.state) {
            Download.STATE_COMPLETED -> notificationHelper.buildDownloadCompletedNotification(
                this, android.R.drawable.stat_sys_download_done, null, "$label 下载完成",
            ).also { notify(download.request.id.hashCode(), it) }
            Download.STATE_FAILED -> notificationHelper.buildDownloadFailedNotification(
                this, android.R.drawable.stat_notify_error, null, "$label 下载失败，可在下载管理里重试",
            ).also { notify(download.request.id.hashCode(), it) }
        }
    }

    private fun notify(id: Int, notification: Notification) {
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(id, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "episode_downloads"
        private const val FOREGROUND_NOTIFICATION_ID = 0x1D0D
    }
}
