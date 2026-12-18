package com.flexyboard.app.extensions

import com.flexyboard.app.R
import java.util.UUID

internal const val MAX_SAVED_TEXT = 4096
internal const val MAX_PINNED_CLIPS = 40
internal const val MAX_SNIPPETS = 100

internal enum class ClipRetention(val hours: Long?, val label: Int) {
    HOUR(1, R.string.clip_hour),
    DAY(24, R.string.clip_day),
    WEEK(168, R.string.clip_week),
    MONTH(720, R.string.clip_month),
    MANUAL(null, R.string.clip_manual)
}

internal data class SavedClip(
    val id: String,
    val text: String,
    val created: Long,
    val copied: Long = created,
    val pinned: Boolean = false
)

internal data class ClipHistory(
    val enabled: Boolean = false,
    val limit: Int = 100,
    val retention: ClipRetention = ClipRetention.DAY,
    val deduplicate: Boolean = true,
    val clips: List<SavedClip> = emptyList()
) {
    fun cleaned(now: Long): ClipHistory {
        if (!enabled) return copy(clips = emptyList())
        val cutoff = retention.hours?.let { now - it * 3_600_000L }
        val ordered = clips.sortedByDescending(SavedClip::copied)
        val active = ordered.filter(SavedClip::pinned) +
            ordered.filter { !it.pinned && (cutoff == null || it.copied > cutoff) }
        val distinct = if (deduplicate) active.distinctBy(SavedClip::text) else active
        val pinned = distinct.filter(SavedClip::pinned).take(MAX_PINNED_CLIPS)
        val recent = distinct.filterNot(SavedClip::pinned).take(limit.coerceIn(1, 100))
        return copy(clips = pinned + recent)
    }

    fun record(text: String, now: Long): ClipHistory {
        val history = cleaned(now)
        if (!history.enabled || !validSavedText(text)) return history
        val match = history.clips.firstOrNull { history.deduplicate && it.text == text }
        val clip = match?.copy(copied = maxOf(match.copied, now)) ?: SavedClip(UUID.randomUUID().toString(), text, now)
        return history.copy(clips = history.clips.filterNot { it.id == clip.id } + clip).cleaned(now)
    }

    fun togglePin(id: String): ClipHistory {
        val clip = clips.firstOrNull { it.id == id } ?: return this
        if (!clip.pinned && clips.count(SavedClip::pinned) >= MAX_PINNED_CLIPS) return this
        return copy(clips = clips.map { if (it.id == id) it.copy(pinned = !it.pinned) else it })
    }
}

internal enum class SnippetKind(val label: Int) {
    CUSTOM(R.string.snippet_custom),
    EMAIL(R.string.snippet_email),
    PHONE(R.string.snippet_phone),
    NAME(R.string.snippet_name),
    ADDRESS(R.string.snippet_address),
    SIGNATURE(R.string.snippet_signature),
    LINK(R.string.snippet_link),
    PHRASE(R.string.snippet_phrase)
}

internal data class Snippet(
    val id: String,
    val title: String,
    val text: String,
    val kind: SnippetKind,
    val favorite: Boolean,
    val modified: Long
)

internal fun validSavedText(text: CharSequence) = text.length in 1..MAX_SAVED_TEXT && text.isNotBlank()

internal fun savedTextPreview(text: String): String =
    text.lineSequence().first().let {
        val end = it.offsetByCodePoints(0, minOf(36, it.codePointCount(0, it.length)))
        it.substring(0, end) + if (end < text.length) "…" else ""
    }
