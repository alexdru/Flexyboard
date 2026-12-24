package flexyboard.engine

import java.util.regex.Pattern

@JvmInline value class EditorOwner(val value: Long)
@JvmInline value class Revision(val value: Long) {
    init { require(value in 0 until Long.MAX_VALUE) }
    internal fun next() = Revision(value + 1)
}

data class TextRange(val start: Int, val end: Int) {
    init { require(start >= 0 && end >= start) }
    val length get() = end - start
}

data class Selection(val anchor: Int, val focus: Int = anchor) {
    init { require(anchor >= 0 && focus >= 0) }
    val range get() = TextRange(minOf(anchor, focus), maxOf(anchor, focus))
    val collapsed get() = anchor == focus
}

const val SNAPSHOT_LIMIT = 200_000

data class TextWindow(
    val start: Int,
    val text: String,
    val truncatedLeft: Boolean = start != 0,
    val truncatedRight: Boolean = false,
) {
    init {
        require(start >= 0 && text.length <= SNAPSHOT_LIMIT && start <= Int.MAX_VALUE - text.length)
        require(truncatedLeft == (start != 0))
    }
    val end get() = start + text.length
    fun covers(range: TextRange) = range.start >= start && range.end <= end
    fun read(range: TextRange): String? =
        if (covers(range)) text.substring(range.start - start, range.end - start) else null
}

data class EditorSnapshot(
    val owner: EditorOwner,
    val revision: Revision,
    val selection: Selection?,
    val composing: TextRange? = null,
    val window: TextWindow? = null,
)

data class InputVersion(
    val owner: EditorOwner,
    val revision: Revision,
    val session: Long,
    val geometry: Long,
    val language: Long,
)

enum class EditorAction { ENTER, SEARCH, SEND, DONE, NEXT }

sealed interface EditorOperation {
    data class Replace(val range: TextRange, val expected: String, val text: String) : EditorOperation
    data class SetSelection(val selection: Selection) : EditorOperation
    data class SetComposing(val range: TextRange?) : EditorOperation
    data class InsertLiteral(val text: String) : EditorOperation
    data object DeleteBackward : EditorOperation
    data object DeleteWordBackward : EditorOperation
    data class MoveCursor(val steps: Int, val extend: Boolean) : EditorOperation
    data class PerformAction(val action: EditorAction) : EditorOperation
}

enum class EditMode { VERIFIED, SAFE_FALLBACK }

@ConsistentCopyVisibility
data class EditPlan internal constructor(
    val id: Long,
    val version: InputVersion,
    val selection: Selection?,
    val composing: TextRange?,
    val operations: List<EditorOperation>,
    val mode: EditMode,
)

enum class AckStatus { APPLIED, REFUSED, PARTIAL, CONNECTION_CHANGED }

data class EditAck(
    val planId: Long,
    val version: InputVersion,
    val status: AckStatus,
    val snapshot: EditorSnapshot?,
)

internal object Graphemes {
    private val cluster = Pattern.compile("\\X")

    fun boundaries(text: String): List<Int> = buildList {
        add(0)
        val matcher = cluster.matcher(text)
        while (matcher.find()) add(matcher.end())
    }

    fun move(text: String, at: Int, steps: Int): Int {
        val edges = boundaries(text)
        val found = edges.binarySearch(at)
        val index = if (found >= 0) found else if (steps < 0) -found - 1 else -found - 2
        return edges[(index.toLong() + steps).coerceIn(0, edges.lastIndex.toLong()).toInt()]
    }

    fun previousWord(text: String, at: Int): Int {
        var index = at
        while (index > 0) {
            val cp = text.codePointBefore(index)
            if (cp == 10 || cp == 13 || Character.isLetterOrDigit(cp) || isMark(cp)) break
            index -= Character.charCount(cp)
        }
        while (index > 0) {
            val cp = text.codePointBefore(index)
            if (!Character.isLetterOrDigit(cp) && !isMark(cp) && cp != 39 && cp != 0x2019) break
            index -= Character.charCount(cp)
        }
        // Keep the entire grapheme if the scan stops inside it.
        val edges = boundaries(text)
        val found = edges.binarySearch(index)
        return if (found >= 0) index else edges[-found - 2]
    }

    private fun isMark(cp: Int) = Character.getType(cp) in listOf(
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
    )
}
