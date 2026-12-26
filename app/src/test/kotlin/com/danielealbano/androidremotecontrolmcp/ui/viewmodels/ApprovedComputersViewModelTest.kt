package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import app.cash.turbine.test
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputer
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
@DisplayName("ApprovedComputersViewModel")
class ApprovedComputersViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val laptop = PairedComputer("a", "Laptop", "hash", createdAtMs = 1, lastUsedAtMs = 2)
    private val repository =
        mockk<PairedComputers>(relaxed = true) { every { observe() } returns MutableStateFlow(listOf(laptop)) }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `lists the computers and removes the chosen one`() =
        runTest {
            val viewModel = ApprovedComputersViewModel(repository, dispatcher)
            viewModel.computers.test {
                assertEquals(listOf(laptop), expectMostRecentItem())
                cancelAndIgnoreRemainingEvents()
            }

            viewModel.remove("a")

            coVerify(exactly = 1) { repository.remove("a") }
        }
}
