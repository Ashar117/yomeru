package eu.kanade.tachiyomi.ui.reader.quote

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import java.util.UUID

/**
 * Data class representing a saved quote from a novel chapter
 */
@Serializable
data class Quote(
    @ProtoNumber(1) val id: String = UUID.randomUUID().toString(),
    @ProtoNumber(2) val chapterName: String,
    @ProtoNumber(3) val content: String,
    @ProtoNumber(4) val timestamp: Long = System.currentTimeMillis(),
    /** 0-based index of the paragraph the selection starts in, or null if unknown. */
    @ProtoNumber(5) val paragraphIndex: Int? = null,
    /**
     * How many visible characters of the chapter come before the highlighted text, or null if it is not highlighted.
     */
    @ProtoNumber(6) val start: Int? = null,
    /** The words in the chapter, if [content] was edited since. */
    @ProtoNumber(7) val marked: String? = null,
) {
    companion object {
        /**
         * Create a new quote with the given parameters
         */
        fun create(
            chapterName: String,
            content: String,
            paragraphIndex: Int? = null,
        ): Quote {
            return Quote(
                chapterName = chapterName,
                content = content.trim(),
                paragraphIndex = paragraphIndex,
            )
        }
    }
}

/**
 * Data class representing a collection of quotes for a specific novel
 */
@Serializable
data class NovelQuotes(
    val quotes: List<Quote> = emptyList(),
)
