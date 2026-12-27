package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import android.content.Context
import android.net.Uri
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionFile
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionSelector
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionStep
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedAction
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedActionStore
import com.danielealbano.androidremotecontrolmcp.services.apps.AppIconCache
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@DisplayName("AppsViewModel")
class AppsViewModelTest {
    @TempDir
    lateinit var folder: File

    private val dispatcher = UnconfinedTestDispatcher()
    private val context = mockk<Context>()
    private val file = mockk<Uri>()
    private val icons =
        mockk<AppIconCache> {
            every { load(any()) } returns null
            every { isInstalled(any()) } answers { firstArg<String>() != "com.zebra" }
            every { nameOf("com.zebra") } returns "A first"
            every { nameOf("com.apple") } returns "Z last"
        }
    private lateinit var store: LearnedActionStore

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = LearnedActionStore(File(folder, "actions"))
        listOf(action("a", "com.apple"), action("b", "com.apple"), action("c", "com.zebra")).forEach(store::save)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun action(
        name: String,
        packageId: String,
    ) = LearnedAction(
        name = name,
        description = name,
        packageId = packageId,
        parameters = emptyList(),
        steps = listOf(ActionStep("press_back")),
        verify = ActionSelector("text", "Done"),
    )

    private fun TestScope.started(): AppsViewModel {
        val viewModel = AppsViewModel(context, store, icons, dispatcher)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun imported(vararg actions: LearnedAction) {
        every { context.contentResolver.openInputStream(file) } returns
            ActionFile.encode(actions.toList()).byteInputStream()
    }

    @Test
    fun `lists apps by their name with the state of their switches`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.setOn("com.zebra", false)
            viewModel.setOn("a", false)

            val apps = viewModel.state.value.apps

            assertEquals(listOf("A first" to false, "Z last" to true), apps.map { it.name to it.isOn })
            assertEquals(listOf(false, true), apps.last().actions.map { it.isOn })
            assertEquals(listOf(false, true), apps.map { it.isInstalled })
        }

    @Test
    fun `an action saved while the tab is open shows up`() =
        runTest(dispatcher) {
            val viewModel = started()

            store.save(action("d", "com.zebra"))

            assertEquals(setOf("c", "d", "a", "b"), viewModel.state.value.names)
        }

    @Test
    fun `selected actions are exported, then deleted`() =
        runTest(dispatcher) {
            val viewModel = started()
            val written = ByteArrayOutputStream()
            every { context.contentResolver.openOutputStream(file, "wt") } returns written

            viewModel.selectTo("com.apple")
            viewModel.export(file)

            assertEquals(listOf("a", "b"), ActionFile.decode(written.toString())?.map { it.name })
            assertEquals(R.plurals.apps_exported, viewModel.messages.first().resId)
            assertNull(viewModel.state.value.selection)

            viewModel.delete(setOf("a", "b"))

            assertEquals(setOf("c"), viewModel.state.value.names)
            assertEquals(2, viewModel.messages.first().quantity)
        }

    @Test
    fun `an import selects only new actions and saves them switched off`() =
        runTest(dispatcher) {
            val viewModel = started()
            imported(action("a", "com.apple").copy(description = "changed"), action("new", "com.apple"))

            viewModel.readImport(file)

            val shown = viewModel.state.value
            assertEquals(setOf("a", "new"), shown.names)
            assertEquals(setOf("new"), shown.selected)
            assertEquals(
                listOf(true, false),
                shown.apps
                    .single()
                    .actions
                    .map { it.isReplaced },
            )

            viewModel.import()

            assertEquals(setOf("new"), store.switchedOff())
            assertEquals("a", store.find("a")?.description)
            assertEquals(setOf("c", "a", "b", "new"), viewModel.state.value.names)
            assertNull(viewModel.state.value.importCount)
        }

    @Test
    fun `leaving an import saves nothing, and a wrong file changes nothing`() =
        runTest(dispatcher) {
            val viewModel = started()
            imported(action("new", "com.apple"))
            viewModel.readImport(file)
            viewModel.stopSelecting()
            assertEquals(setOf("c", "a", "b"), viewModel.state.value.names)

            every { context.contentResolver.openInputStream(file) } returns "hello".byteInputStream()
            viewModel.readImport(file)

            assertEquals(R.string.apps_import_invalid, viewModel.messages.first().resId)
            assertNull(viewModel.state.value.selection)
        }

    @Test
    fun `an action that cannot be read is told, not left out`() =
        runTest(dispatcher) {
            File(folder, "actions/broken.json").writeText("{")

            assertTrue(started().state.value.isUnreadable)
        }
}
