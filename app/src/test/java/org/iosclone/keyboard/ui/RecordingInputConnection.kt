package org.iosclone.keyboard.ui

import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper

/** Records exactly what the keyboard dispatches through the InputConnection. */
class RecordingInputConnection(delegate: InputConnection) : InputConnectionWrapper(delegate, true) {
    val commits = ArrayList<String>()
    val actions = ArrayList<Int>()
    var beforeCursorCalls = 0
    var commitResult: Boolean = true
    var actionResult: Boolean = true
    /** Simulate an editor that ignores Paste while returning true (IPC dispatched). */
    var ignoreEditorPaste: Boolean = false
    var onCommit: (() -> Unit)? = null
    var onAction: (() -> Unit)? = null

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
        beforeCursorCalls++
        return super.getTextBeforeCursor(n, flags)
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        commits += text?.toString() ?: "null"
        onCommit?.invoke()
        if (!commitResult) return false
        return super.commitText(text, newCursorPosition)
    }

    override fun performContextMenuAction(id: Int): Boolean {
        actions += id
        onAction?.invoke()
        if (!actionResult) return false
        if (ignoreEditorPaste) return true
        return super.performContextMenuAction(id)
    }
}
