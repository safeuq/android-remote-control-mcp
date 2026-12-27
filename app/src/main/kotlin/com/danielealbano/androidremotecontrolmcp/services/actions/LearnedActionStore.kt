package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** The learned actions, one JSON file per action in [directory], and which of them the user switched off. */
class LearnedActionStore(
    private val directory: File,
) {
    private val _changes = MutableStateFlow(0)

    /** Goes up at every change, for a screen to read the actions again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    fun list(): List<LearnedAction> =
        directory
            .listFiles { file -> file.extension == EXTENSION }
            .orEmpty()
            .sortedBy { it.name }
            .map(::read)

    fun find(name: String): LearnedAction? = fileOf(name).takeIf { it.isFile }?.let(::read)

    /** Writes [action] whole or not at all, replacing the one of the same name. */
    @Synchronized
    fun save(action: LearnedAction) {
        write(fileOf(action.name), JSON.encodeToString(action))
        _changes.update { it + 1 }
    }

    /** True when there was an action called [name] to delete. */
    @Synchronized
    fun delete(name: String): Boolean {
        val deleted = Files.deleteIfExists(fileOf(name).toPath())
        if (deleted) {
            // A switch without an action is on no screen, so the user could not turn it on again
            val left = runCatching { list() }.getOrNull()?.map { it.packageId }
            val kept = switchedOff().filter { it != name && (left == null || !isApp(it) || it in left) }
            writeOff(kept.toSet())
            _changes.update { it + 1 }
        }
        return deleted
    }

    /** The names of the actions, and the package names of the apps, that agents may not use. */
    @Synchronized
    fun switchedOff(): Set<String> = if (offFile.isFile) offFile.readLines().toSet() else emptySet()

    /** Switches [names], each of an action or the package name of an app, on or off. */
    @Synchronized
    fun setOn(
        names: Set<String>,
        on: Boolean,
    ) {
        writeOff(if (on) switchedOff() - names else switchedOff() + names)
        _changes.update { it + 1 }
    }

    private fun isApp(switchedOff: String) = !NAME_PATTERN.matches(switchedOff)

    private val offFile get() = File(directory, OFF_FILE)

    private fun writeOff(names: Set<String>) = write(offFile, names.joinToString("\n"))

    private fun write(
        file: File,
        text: String,
    ) {
        Files.createDirectories(directory.toPath())
        val temporary = File(directory, "${file.name}.tmp")
        temporary.writeText(text)
        Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
    }

    private fun read(file: File): LearnedAction =
        try {
            JSON.decodeFromString(file.readText())
        } catch (unreadable: SerializationException) {
            throw McpToolException.InternalError(
                "The saved action '${file.nameWithoutExtension}' cannot be read",
                unreadable,
            )
        }

    // The name becomes a file name, so it is checked on every way in
    private fun fileOf(name: String): File {
        requireValidName("name", name)
        return File(directory, "$name.$EXTENSION")
    }

    companion object {
        private const val EXTENSION = "json"

        // An action name has no dash, so this is never one of them
        private const val OFF_FILE = "switched-off"
        private val JSON = Json { ignoreUnknownKeys = true }
        private val NAME_PATTERN = Regex("[a-z0-9_]{1,64}")

        /** Throws unless [value] (the [what] of an action or parameter) is made of `a-z`, `0-9` and `_`. */
        internal fun requireValidName(
            what: String,
            value: String,
        ) {
            if (!NAME_PATTERN.matches(value)) {
                throw McpToolException.InvalidParams(
                    "Invalid $what '$value': use 1 to 64 lowercase letters, digits and underscores",
                )
            }
        }
    }
}
