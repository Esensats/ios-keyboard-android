package org.iosclone.keyboard.debugtools

import android.view.autofill.AutofillId

/** Debug-only in-process handoff from the synthetic provider to its auth activity. */
object SyntheticAuthState {
    var ids: Array<AutofillId> = emptyArray()
    var values: Array<String> = emptyArray()

    fun clear() { ids = emptyArray(); values = emptyArray() }
}
