package com.github.jayteealao.crumbs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import timber.log.Timber

class CrashReportingTreeTest {
    private val lines = mutableListOf<String>()
    private val errors = mutableListOf<Throwable>()

    private val tree =
        CrashReportingTree(
            object : CrashReportingTree.Sink {
                override fun log(line: String) {
                    lines += line
                }

                override fun recordException(t: Throwable) {
                    errors += t
                }
            },
        )

    @After
    fun tearDown() = Timber.uprootAll()

    @Test
    fun forwardsWarningsAndErrors_dropsDebugAndInfo() {
        Timber.plant(tree)
        val boom = IllegalStateException("boom")
        Timber.tag("IncrementalSync").d("batch 3")
        Timber.tag("IncrementalSync").i("started")
        Timber.tag("IncrementalSync").w("fetch_failed_retry attempt=1")
        Timber.tag("IncrementalSync").e(boom, "firestore_failed")

        assertEquals(
            listOf("W/IncrementalSync: fetch_failed_retry attempt=1", "E/IncrementalSync: firestore_failed"),
            lines.map { it.substringBefore("\n") },
        )
        assertEquals(listOf<Throwable>(boom), errors)
    }
}
