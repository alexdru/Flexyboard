package com.flexyboard.app.editor

data class EditorSnapshot(val text: String = "", val selectionStart: Int = 0, val selectionEnd: Int = 0)
enum class Decoration { NONE, SUGGESTION, INPUTTING, CONVERTING }

interface EditorPort {
    fun snapshot(): EditorSnapshot?
    fun beginBatch()
    fun endBatch()
    fun selection(start: Int, end: Int)
    fun region(start: Int, end: Int)
    fun compose(text: String, cursor: Int, decoration: Decoration = Decoration.NONE, split: Int = 0)
    fun commit(text: String, cursor: Int)
    fun correction(offset: Int, original: String, replacement: String)
    fun delete(before: Int, after: Int)
    fun key(code: Int)
    fun enter()
}
