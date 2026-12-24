package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** The learned actions, one JSON file per action in [directory]. */
class LearnedActionStore(
    private val directory: File,
) {
    fun list(): List<LearnedAction> =
        directory
            .listFiles { file -> file.extension == EXTENSION }
            .orEmpty()
            .sortedBy { it.name }
            .map(::read)

    fun find(name: String): LearnedAction? = fileOf(name).takeIf { it.isFile }?.let(::read)

    /** Writes [action] whole or not at all, replacing the one of the same name. */
    fun save(action: LearnedAction) {
        val file = fileOf(action.name)
        Files.createDirectories(directory.toPath())
        val temporary = File(directory, "${file.name}.tmp")
        temporary.writeText(JSON.encodeToString(action))
        Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
    }

    /** True when there was an action called [name] to delete. */
    fun delete(name: String): Boolean = Files.deleteIfExists(fileOf(name).toPath())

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
