package com.turnertechsolutions.headsupvr.phone

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.runBlocking

/**
 * On-device AI with Gemini Nano, through Google's ML Kit GenAI Prompt API (runs in Android AICore).
 * Free, private (nothing leaves the phone) and works offline, but only on supported phones, such as
 * Pixel 9 and newer or Galaxy S25 / Z Fold7 / Z Flip7 and newer. Elsewhere [status] reports UNSUPPORTED
 * and the app quietly uses cloud AI or the phone's smart replies instead.
 *
 * Docs: https://developers.google.com/ml-kit/genai/prompt/android
 * All calls block; use them from a background thread.
 */
object GeminiNano {
    private const val TAG = "GeminiNano"

    enum class Status(val text: String) {
        UNKNOWN("Checking…"),
        UNSUPPORTED("Not supported on this phone"),
        DOWNLOADABLE("Supported. The model needs a one-time download"),
        DOWNLOADING("Downloading the model…"),
        READY("Ready on this phone"),
        ERROR("Couldn't check")
    }

    @Volatile private var model: GenerativeModel? = null
    @Volatile private var cached = Status.UNKNOWN
    @Volatile private var checkedAt = 0L

    /** Last known status without blocking. */
    val lastStatus: Status get() = cached

    private fun client(): GenerativeModel = model ?: synchronized(this) {
        model ?: Generation.getClient().also { model = it }
    }

    /** Checks with AICore (a few hundred ms). Cached for 10 minutes unless [force]. */
    @Synchronized
    fun status(c: Context, force: Boolean = false): Status {
        val fresh = System.currentTimeMillis() - checkedAt < 10 * 60_000
        if (!force && fresh && cached != Status.UNKNOWN) return cached
        cached = try {
            when (runBlocking { client().checkStatus() }) {
                FeatureStatus.AVAILABLE -> Status.READY
                FeatureStatus.DOWNLOADABLE -> Status.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> Status.DOWNLOADING
                FeatureStatus.UNAVAILABLE -> Status.UNSUPPORTED
                else -> Status.UNSUPPORTED
            }
        } catch (e: Throwable) {
            // No AICore, old Play services, or an unsupported chip.
            Log.i(TAG, "Gemini Nano not available: $e")
            Status.UNSUPPORTED
        }
        checkedAt = System.currentTimeMillis()
        return cached
    }

    fun isReady(c: Context): Boolean = status(c) == Status.READY

    /** Downloads the model (once per phone; AICore shares it between apps). Reports progress text. */
    fun download(c: Context, progress: (String) -> Unit): Boolean {
        var total = 0L
        var ok = false
        try {
            runBlocking {
                client().download().collect { s ->
                    when (s) {
                        is DownloadStatus.DownloadStarted -> {
                            total = s.bytesToDownload
                            progress("Downloading ${mb(total)}…")
                        }
                        is DownloadStatus.DownloadProgress -> {
                            val pct = if (total > 0) " (${s.totalBytesDownloaded * 100 / total}%)" else ""
                            progress("Downloading… ${mb(s.totalBytesDownloaded)}$pct")
                        }
                        is DownloadStatus.DownloadCompleted -> { ok = true; progress("Download complete") }
                        is DownloadStatus.DownloadFailed -> progress("Download failed: ${s.e.message}")
                    }
                }
            }
        } catch (e: Throwable) {
            progress("Download failed: ${e.message ?: e.javaClass.simpleName}")
        }
        status(c, force = true)
        return ok
    }

    fun generate(c: Context, prompt: String): String {
        if (!isReady(c)) throw Ai.AiException("Gemini Nano isn't ready on this phone.")
        val response = runBlocking {
            client().generateContent(
                generateContentRequest(TextPart(prompt)) {
                    temperature = 0.6f
                    topK = 16
                    maxOutputTokens = 256
                }
            )
        }
        return response.candidates.firstOrNull()?.text.orEmpty()
    }

    private fun mb(bytes: Long) = if (bytes <= 0) "" else "%.0f MB".format(bytes / 1_048_576.0)
}
