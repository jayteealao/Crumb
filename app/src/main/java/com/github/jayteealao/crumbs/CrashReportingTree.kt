package com.github.jayteealao.crumbs

import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics
import timber.log.Timber

/**
 * The release-build Timber tree. Debug and info logs are dropped (they are per-batch
 * and per-tweet noise). A warning or an error becomes a Crashlytics breadcrumb, keyed
 * by its tag, and an error that carries a throwable is recorded as a non-fatal, so a
 * production sync, sign-in or connect failure leaves a trace for the operator.
 */
class CrashReportingTree(
    private val sink: Sink = CrashlyticsSink,
) : Timber.Tree() {
    /** Where reports go; a seam for tests. */
    interface Sink {
        fun log(line: String)

        fun recordException(t: Throwable)
    }

    override fun isLoggable(
        tag: String?,
        priority: Int,
    ): Boolean = priority >= Log.WARN

    override fun log(
        priority: Int,
        tag: String?,
        message: String,
        t: Throwable?,
    ) {
        val level = if (priority >= Log.ERROR) "E" else "W"
        sink.log("$level/${tag ?: "-"}: $message")
        if (t != null && priority >= Log.ERROR) sink.recordException(t)
    }

    private object CrashlyticsSink : Sink {
        override fun log(line: String) = FirebaseCrashlytics.getInstance().log(line)

        override fun recordException(t: Throwable) = FirebaseCrashlytics.getInstance().recordException(t)
    }
}
