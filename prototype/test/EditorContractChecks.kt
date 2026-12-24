package flexyboard.engine

fun main() {
    val editor = EditorSimulator("red cat", Selection(7, 4))
    val start = editor.snapshot()
    val plan = EditPlan(
        1, InputVersion(start.owner, start.revision, 1, 1, 1), start.selection, null,
        listOf(EditorOperation.Replace(TextRange(4, 7), "cat", "dog"),
            EditorOperation.SetComposing(TextRange(4, 7))), EditMode.VERIFIED,
    )
    check(editor.apply(plan, refuseAt = 0).status == AckStatus.REFUSED)
    check(editor.snapshot() == start && !editor.batchOpen)
    check(editor.apply(plan, refuseAt = 1).status == AckStatus.PARTIAL)
    check(editor.text == "red dog" && editor.selection == Selection(7) && editor.composing == null)
    check(editor.apply(plan).status == AckStatus.REFUSED && !editor.batchOpen)

    val other = EditorSimulator("red cat", Selection(7, 4))
    val lost = other.apply(plan, switchAt = 1)
    check(lost.status == AckStatus.CONNECTION_CHANGED && lost.snapshot?.owner != start.owner)
    check(other.text.isEmpty() && other.composing == null && !other.batchOpen)

    val success = EditorSimulator("red cat", Selection(7, 4))
    check(success.apply(plan).status == AckStatus.APPLIED)
    check(success.composing == TextRange(4, 7) && success.apply(plan).status == AckStatus.REFUSED)
    check(Graphemes.boundaries("e\u0301👩🏽‍💻🇷🇺") == listOf(0, 2, 9, 13))
    println("Editor simulator checks passed")
}
