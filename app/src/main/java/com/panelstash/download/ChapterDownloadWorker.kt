package com.panelstash.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.panelstash.AppContainer
import com.panelstash.PanelStashApp
import com.panelstash.data.db.ChapterEntity
import com.panelstash.data.db.DownloadEntity
import com.panelstash.data.db.DownloadState
import com.panelstash.data.db.ManhwaEntity
import com.panelstash.source.PageImage
import com.panelstash.source.PageQuality
import com.panelstash.source.SourceError
import com.panelstash.source.httpsImageUrl
import com.panelstash.source.shortLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * One title's download queue. Chapters are taken in reading order and fetched one after another,
 * which keeps a series ordered and stops a mass download from opening a dozen connections to the
 * same source at once.
 */
class ChapterDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    /** The download row was deleted while this chapter was being fetched. */
    private class ChapterRemoved : Exception()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val container = (applicationContext as PanelStashApp).container
        val ownerManhwaId = inputData.getLong(KEY_MANHWA_ID, -1L)
        if (ownerManhwaId <= 0) return@withContext Result.failure()
        val owner = container.db.manhwaDao().byId(ownerManhwaId) ?: return@withContext Result.failure()

        // Loop until no queued chapter is left, so a chapter queued while the worker is running
        // is picked up on the next pass instead of waiting for another work request.
        while (!isStopped) {
            val pending = container.downloads.pendingFor(ownerManhwaId)
            if (pending.isEmpty()) break
            var handled = false
            for (row in pending) {
                if (isStopped) break
                // Deleted rows, and rows another worker already claimed, are skipped.
                if (container.downloads.stateOf(row.chapterId) != DownloadState.QUEUED) continue
                val chapter = container.db.chapterDao().byId(row.chapterId) ?: continue
                val chapterManhwa = container.db.manhwaDao().byId(chapter.manhwaId) ?: continue
                handled = true
                downloadChapter(container, owner, chapterManhwa, chapter, row)
            }
            if (!handled) break
        }
        Result.success()
    }

    private suspend fun downloadChapter(
        container: AppContainer,
        owner: ManhwaEntity,
        chapterManhwa: ManhwaEntity,
        chapter: ChapterEntity,
        row: DownloadEntity,
    ) {
        val quality = runCatching { PageQuality.valueOf(row.quality) }
            .getOrDefault(container.settings.downloadQuality)
        var dir: File? = null
        var lastLabel = "Failed"

        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                if (isStopped) throw CancellationException("Cancelled")
                if (container.downloads.stateOf(chapter.id) == null) return
                val pages = resolvePages(container, chapter, quality)
                if (pages.isEmpty()) throw SourceError.Unavailable()

                val targetDir = container.downloads.begin(
                    ownerManhwaId = owner.id,
                    manhwa = chapterManhwa,
                    chapter = chapter,
                    quality = quality,
                    meteredAllowed = row.meteredAllowed,
                )
                dir = targetDir
                DownloadNotifications.notifyProgress(applicationContext, owner.title, chapter.numberText, 0f)

                var written = 0L
                for (page in pages) {
                    if (isStopped) throw CancellationException("Cancelled")
                    if (container.downloads.stateOf(chapter.id) == null) throw ChapterRemoved()
                    // Android will not fetch cleartext, and the image hosts answer HTTPS too.
                    val url = httpsImageUrl(page.url)
                    val target = container.downloads.pageFile(targetDir, page.index, url)
                    container.imageClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw if (response.code == 404) SourceError.Unavailable() else SourceError.Transient()
                        }
                        target.outputStream().use { output -> response.body.byteStream().copyTo(output) }
                        written += target.length()
                    }
                    DownloadNotifications.notifyProgress(
                        applicationContext,
                        owner.title,
                        chapter.numberText,
                        (page.index + 1f) / pages.size,
                    )
                }

                if (isStopped) throw CancellationException("Cancelled")
                container.downloads.complete(owner.id, chapter.id, targetDir, written, quality)
                DownloadNotifications.notifyDone(applicationContext, owner.title, chapter.numberText)
                return
            } catch (removed: ChapterRemoved) {
                dir?.deleteRecursively()
                return
            } catch (cancelled: CancellationException) {
                // WorkManager stopped the job: the process died, the constraints were lost, or
                // the work was cancelled. Close the row out, or it reads "downloading" for ever.
                withContext(NonCancellable) {
                    container.downloads.fail(owner.id, chapter.id, dir, quality, "Cancelled")
                    DownloadNotifications.notifyFailed(applicationContext, owner.title, chapter.numberText)
                }
                throw cancelled
            } catch (error: SourceError) {
                dir?.deleteRecursively()
                lastLabel = error.shortLabel()
                if (!error.retryable() || attempt >= MAX_ATTEMPTS) break
                if (isStopped) throw CancellationException("Cancelled")
                delay(RETRY_DELAY_MS * attempt)
            } catch (error: Exception) {
                dir?.deleteRecursively()
                lastLabel = "Failed"
                if (attempt >= MAX_ATTEMPTS) break
                if (isStopped) throw CancellationException("Cancelled")
                delay(RETRY_DELAY_MS * attempt)
            }
        }
        container.downloads.fail(owner.id, chapter.id, dir, quality, lastLabel)
        DownloadNotifications.notifyFailed(applicationContext, owner.title, chapter.numberText)
    }

    /**
     * Resolves the chapter on its own source, not on the title's first source: a merged profile
     * mixes chapters from several sites. When that copy cannot serve its pages, another stored
     * copy of the same chapter number stands in, exactly as the reader does.
     */
    private suspend fun resolvePages(
        container: AppContainer,
        chapter: ChapterEntity,
        quality: PageQuality,
    ): List<PageImage> {
        val source = container.sources.get(chapter.sourceId)
        val first = runCatching { source.pages(chapter.remoteId, quality).images }
        first.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        val error = first.exceptionOrNull()

        val title = container.db.manhwaDao().byId(chapter.manhwaId)?.title.orEmpty()
        if (title.isNotBlank()) {
            val copies = runCatching {
                container.library.siblingCopies(title, chapter.numberText, chapter.id)
            }.getOrDefault(emptyList())
            for ((copy, _) in copies) {
                val pages = runCatching {
                    container.sources.get(copy.sourceId).pages(copy.remoteId, quality).images
                }.getOrNull()
                if (!pages.isNullOrEmpty()) return pages
            }
        }
        throw error ?: SourceError.Unavailable()
    }

    private fun SourceError.retryable(): Boolean = when (this) {
        is SourceError.RateLimited, is SourceError.Transient, is SourceError.Offline -> true
        // A ban pauses the source for ten minutes; a terminal chapter has nothing to retry.
        is SourceError.Banned, is SourceError.Unavailable -> false
    }

    companion object {
        const val KEY_MANHWA_ID = "manhwa_id"

        /** Attempts per chapter before it is shown as failed. */
        private const val MAX_ATTEMPTS = 3

        private const val RETRY_DELAY_MS = 1_500L
    }
}
