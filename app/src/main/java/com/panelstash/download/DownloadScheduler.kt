package com.panelstash.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.panelstash.data.db.ManhwaEntity

/**
 * One work item per title, not per chapter. The worker drains that title's queued chapters in
 * reading order, one at a time, so a whole series downloads in sequence instead of several
 * chapters racing each other and tripping a source's rate limit.
 *
 * Unmetered by default; a queue explicitly allowed to use mobile data passes
 * meteredAllowed = true for that queue only.
 */
class DownloadScheduler(private val context: Context) {

    fun enqueue(manhwa: ManhwaEntity, meteredAllowed: Boolean) {
        val networkType = if (meteredAllowed) NetworkType.CONNECTED else NetworkType.UNMETERED
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()

        val request = OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(
                Data.Builder()
                    .putLong(ChapterDownloadWorker.KEY_MANHWA_ID, manhwa.id)
                    .build(),
            )
            .addTag("title-${manhwa.id}")
            .build()

        // APPEND_OR_REPLACE never loses a chapter queued while the current worker is finishing:
        // a running worker picks the new row up on its next pass, and the appended one exits
        // quietly if nothing is left.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "download-queue-${manhwa.id}",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
        DownloadNotifications.ensureChannel(context)
    }
}
