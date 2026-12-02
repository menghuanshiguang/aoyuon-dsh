package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.WorkspaceFilesListContract

/** One workspace entry the engine listed. `path` is what a later list/read call takes. */
data class WorkspaceEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long?,
)

/**
 * Read-only view of one session's workspace, through the engine's own `workspaceFiles/list` and
 * `workspaceFiles/read`. The engine owns the sandbox; this class only renders what it answered.
 */
class WorkspaceFiles(private val connection: LocalEngineConnection) {

    fun list(sessionId: String, path: String = "."): List<WorkspaceEntry> {
        val result = connection.listWorkspaceFiles(sessionId, path)
        return result.entries
            .map { entry ->
                WorkspaceEntry(
                    name = entry.name,
                    path = joinPath(path, entry.name),
                    isDirectory = entry.type == WorkspaceFilesListContract.ResultValueEntriesItemType.DIRECTORY,
                    size = entry.size?.toLong(),
                )
            }
            .sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun read(sessionId: String, path: String): String = connection.readWorkspaceFile(sessionId, path).text

    companion object {
        fun joinPath(parent: String, name: String): String =
            if (parent == "." || parent.isBlank()) name else "$parent/$name"
    }
}
