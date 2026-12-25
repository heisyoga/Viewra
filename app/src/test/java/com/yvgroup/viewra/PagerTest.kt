package com.yvgroup.viewra

import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.ui.common.Pager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PagerTest {
    @Test fun `a slow old query never overwrites a newer one`() = runTest {
        val p = Pager<String, String>(backgroundScope, { it }) { q, _ -> delay(if (q == "A") 1_000 else 10); Page(listOf(q), null) }
        p.load("A")
        testScheduler.advanceTimeBy(5)
        p.load("B")
        testScheduler.advanceTimeBy(5_000)
        assertEquals(listOf("B"), p.state.value.items)
    }

    @Test fun `pages append without duplicates and stop at the end`() = runTest {
        var calls = 0
        val p = Pager<Unit, Int>(this, { "$it" }) { _, t -> calls++; if (t == null) Page(listOf(1, 2, 3), "2") else Page(listOf(3, 4), null) }
        p.load(Unit); advanceUntilIdle()
        p.more(); p.more(); advanceUntilIdle()
        assertEquals(listOf(1, 2, 3, 4), p.state.value.items)
        p.more(); advanceUntilIdle()
        assertEquals(2, calls)
        assertTrue(p.state.value.end)
    }

    @Test fun `an error keeps loaded items and is not retried by scrolling`() = runTest {
        var fail = true
        var calls = 0
        val p = Pager<Unit, Int>(this, { "$it" }) { _, t -> calls++; if (t == null) Page(listOf(1), "x") else if (fail) throw AppError.Offline() else Page(listOf(2), null) }
        p.load(Unit); advanceUntilIdle()
        p.more(); advanceUntilIdle()
        p.more(); p.more(); advanceUntilIdle()
        assertEquals(2, calls)
        assertTrue(p.state.value.error is AppError.Offline)
        fail = false
        p.retry(); advanceUntilIdle()
        assertEquals(listOf(1, 2), p.state.value.items)
        assertNull(p.state.value.error)
    }

    @Test fun `skips pages that were filtered to nothing`() = runTest {
        val p = Pager<Unit, Int>(this, { "$it" }) { _, t -> when (t) { null -> Page(emptyList(), "1"); "1" -> Page(emptyList(), "2"); else -> Page(listOf(9), null) } }
        p.load(Unit); advanceUntilIdle()
        assertEquals(listOf(9), p.state.value.items)
    }
}
