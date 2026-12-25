package app.yomeru.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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

    @Synchronized
    fun add(change: Change) = save((listOf(change) + changes.value).take(KEEP))

    @Synchronized
    fun markUndone(id: Int) = save(changes.value.map { if (it.id == id) it.copy(isUndone = true) else it })

    private fun save(changes: List<Change>) {
        file.parentFile?.mkdirs()
        file.writeText(Json.encodeToString(changes))
        _changes.value = changes
    }

    private companion object {
        const val KEEP = 100
    }
}
