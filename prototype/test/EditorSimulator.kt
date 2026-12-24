package flexyboard.engine

/** In-memory host. A failing batch keeps operations already accepted by the editor. */
internal class EditorSimulator(
    var text: String = "",
    var selection: Selection = Selection(text.length),
    var composing: TextRange? = null,
    var owner: EditorOwner = EditorOwner(1),
    private val exposeText: Boolean = true,
    private val exposeSelection: Boolean = true,
) {
    private var revision = Revision(0)
    val actions = mutableListOf<EditorAction>()
    var batchOpen = false
        private set

    fun snapshot() = EditorSnapshot(
        owner, revision, selection.takeIf { exposeSelection }, composing,
        if (exposeText) textWindow() else null,
    )

    private fun textWindow(): TextWindow {
        if (text.length <= SNAPSHOT_LIMIT) return TextWindow(0, text)
        val start = (selection.focus - SNAPSHOT_LIMIT / 2).coerceIn(0, text.length - SNAPSHOT_LIMIT)
        return TextWindow(start, text.substring(start, start + SNAPSHOT_LIMIT),
            truncatedRight = start + SNAPSHOT_LIMIT < text.length)
    }

    fun external(selection: Selection, composing: TextRange? = null): EditorSnapshot {
        this.selection = selection
        this.composing = composing
        revision = revision.next()
        return snapshot()
    }

    fun apply(plan: EditPlan, refuseAt: Int? = null, switchAt: Int? = null): EditAck {
        fun ack(status: AckStatus) = EditAck(plan.id, plan.version, status, snapshot())
        if (owner != plan.version.owner) return ack(AckStatus.CONNECTION_CHANGED)
        val current = snapshot()
        if (revision != plan.version.revision || current.selection != plan.selection ||
            current.composing != plan.composing) return ack(AckStatus.REFUSED)
        check(!batchOpen)
        batchOpen = true
        try {
            for ((index, operation) in plan.operations.withIndex()) {
                if (index == switchAt) {
                    owner = EditorOwner(owner.value + 1)
                    text = ""
                    selection = Selection(0)
                    composing = null
                    revision = Revision(0)
                }
                if (owner != plan.version.owner) return ack(AckStatus.CONNECTION_CHANGED)
                if (index == refuseAt || !apply(operation)) {
                    if (index > 0) revision = revision.next()
                    return ack(if (index == 0) AckStatus.REFUSED else AckStatus.PARTIAL)
                }
            }
            revision = revision.next()
            return ack(AckStatus.APPLIED)
        } finally {
            batchOpen = false
        }
    }

    private fun replace(range: TextRange, replacement: String) {
        text = text.replaceRange(range.start, range.end, replacement)
        selection = Selection(range.start + replacement.length)
        composing = null
    }

    private fun apply(operation: EditorOperation): Boolean {
        when (operation) {
            is EditorOperation.Replace -> {
                if (operation.range.end > text.length ||
                    text.substring(operation.range.start, operation.range.end) != operation.expected) return false
                replace(operation.range, operation.text)
            }
            is EditorOperation.SetSelection -> {
                if (operation.selection.range.end > text.length) return false
                selection = operation.selection
            }
            is EditorOperation.SetComposing -> {
                if ((operation.range?.end ?: 0) > text.length) return false
                composing = operation.range
            }
            is EditorOperation.InsertLiteral -> replace(selection.range, operation.text)
            EditorOperation.DeleteBackward, EditorOperation.DeleteWordBackward -> {
                val at = selection.focus
                val range = if (!selection.collapsed) selection.range else TextRange(
                    if (operation == EditorOperation.DeleteBackward) Graphemes.move(text, at, -1)
                    else Graphemes.previousWord(text, at), at,
                )
                replace(range, "")
            }
            is EditorOperation.MoveCursor -> {
                val focus = Graphemes.move(text, selection.focus, operation.steps)
                selection = Selection(if (operation.extend) selection.anchor else focus, focus)
                composing = null
            }
            is EditorOperation.PerformAction -> actions += operation.action
        }
        return true
    }
}
