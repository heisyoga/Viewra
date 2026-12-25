package com.yvgroup.viewra

import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.data.sourceChanges
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceChangeTest {
    @Test fun `lists reload only after requests would use the new server`() = runTest {
        val stored = MutableStateFlow(UserSettings(instance = "old.example"))
        val state = MutableStateFlow(stored.value)
        val usedByReload = mutableListOf<String>()
        backgroundScope.launch { sourceChanges(stored, state).collect { usedByReload += state.value.instance } }
        runCurrent()
        stored.value = stored.value.copy(instance = "new.example")
        runCurrent()
        assertEquals("must wait for state", listOf("old.example"), usedByReload)
        state.value = stored.value
        runCurrent()
        assertEquals(listOf("old.example", "new.example"), usedByReload)
    }
}
