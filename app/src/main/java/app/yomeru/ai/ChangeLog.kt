package app.yomeru.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** Something an AI changed, with everything it needs to take it back. */
@Serializable
data class Change(
    val id: Int,
    val time: Long,
    val text: String,
    val isUndone: Boolean = false,
    /** Books and the categories they were in before. */
    val categories: Map<Long, List<Long>> = emptyMap(),
    /** Chapters as they were before. */
    val chapters: List<Progress> = emptyList(),
    /** Books and their notes before. */
    val notes: Map<Long, String> = emptyMap(),
    val newCategory: Long? = null,
    /** An AI took another change back with this. Only the user can undo it, or some AIs would go round in circles. */
    val isUndo: Boolean = false,
) {
    @Serializable
    data class Progress(val id: Long, val read: Boolean, val lastPageRead: Long)
}

/** The latest changes, newest first. They stay on this phone, because the ids in them mean nothing on another one. */
class ChangeLog(private val file: File) {

    private val _changes = MutableStateFlow(
        runCatching { Json.decodeFromString<List<Change>>(file.readText()) }.getOrDefault(emptyList()),
    )
    val changes: StateFlow<List<Change>> = _changes.asStateFlow()

    val nextId get() = (changes.value.firstOrNull()?.id ?: 0) + 1

    /** Whether the changes of the last day need all the room. They have to stay, the user may not know them yet. */
    fun isFull(now: Long) = changes.value.takeWhile { now - it.time < DAY }.sumOf { it.size } >= MAX_SIZE

    @Synchronized
    fun add(change: Change) {
        var size = 0
        save(
            (listOf(change) + changes.value).takeWhile {
                size += it.size
                size <= MAX_SIZE || change.time - it.time < DAY
            },
        )
    }

    @Synchronized
    fun markUndone(id: Int) = save(changes.value.map { if (it.id == id) it.copy(isUndone = true) else it })

    private fun save(changes: List<Change>) {
        file.parentFile?.mkdirs()
        // If the app ends in the middle of this, the old list is still there.
        val new = File(file.path + ".new")
        new.writeText(Json.encodeToString(changes))
        if (!new.renameTo(file)) throw IOException("Couldn't save the list of changes")
        _changes.value = changes
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L

        /** About 5 MB, which is enough for 1000 changes or for 100 000 chapters that were marked. */
        const val MAX_SIZE = 100_000
        val Change.size get() = 100 + chapters.size + categories.size + notes.values.sumOf { it.length } / 50
    }
}
