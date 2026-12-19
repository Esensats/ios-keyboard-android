package org.iosclone.keyboard.debugtools

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.service.autofill.Dataset
import android.widget.RemoteViews
import org.iosclone.keyboard.R

/**
 * Debug-only authentication UI for the synthetic provider's real setAuthentication path.
 * Returns a Dataset in AutofillManager.EXTRA_AUTHENTICATION_RESULT on success, or RESULT_CANCELED.
 * Never logs field values or clipboard text.
 */
class SyntheticAutofillAuthActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "Synthetic vault authentication"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "Debug test provider only"
            textSize = 14f
            setPadding(0, 12, 0, 32)
        })
        root.addView(Button(this).apply {
            text = "Unlock and fill"
            setOnClickListener {
                val ids = SyntheticAuthState.ids
                val values = SyntheticAuthState.values
                val dataset = if (ids.isNotEmpty() && ids.size == values.size) {
                    val rv = RemoteViews(packageName, R.layout.autofill_dataset_row).apply {
                        setTextViewText(R.id.autofill_row_title, "Example Vault")
                        setTextViewText(R.id.autofill_row_subtitle, "Unlocked")
                    }
                    val b = Dataset.Builder(rv).setId("synthetic_unlocked")
                    for (i in ids.indices) {
                        val id: AutofillId = ids[i]
                        b.setValue(id, AutofillValue.forText(values[i]))
                    }
                    b.build()
                } else null
                SyntheticAuthState.clear()
                val result = Intent()
                if (dataset != null) result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
                setResult(if (dataset != null) RESULT_OK else RESULT_CANCELED, result)
                finish()
            }
        })
        root.addView(Button(this).apply {
            text = "Cancel"
            setOnClickListener {
                SyntheticAuthState.clear()
                setResult(RESULT_CANCELED)
                finish()
            }
        })
        setContentView(root)
    }

}
