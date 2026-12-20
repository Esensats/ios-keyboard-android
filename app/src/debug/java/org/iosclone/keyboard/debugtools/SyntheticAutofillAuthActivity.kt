package org.iosclone.keyboard.debugtools

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.Button
import android.widget.FrameLayout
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
        // Translucent dialog-like card: the form stays visible behind it, so Android keeps
        // the AutofillSession alive while real setAuthentication completes.
        val d = resources.displayMetrics.density
        val frame = FrameLayout(this).apply { setBackgroundColor(0x66000000) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), (20 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 20 * d
            }
        }
        root.addView(TextView(this).apply {
            text = "Synthetic vault authentication"
            textSize = 20f
            setTextColor(Color.BLACK)
        })
        root.addView(TextView(this).apply {
            text = "Debug test provider only"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, (6 * d).toInt(), 0, (16 * d).toInt())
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
        frame.addView(root, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        setContentView(frame)
    }

}
