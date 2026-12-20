package org.iosclone.keyboard.debugtools

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.graphics.drawable.Icon
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.iosclone.keyboard.R

/**
 * Debug-only synthetic AutofillService for inline autofill QA. It answers only the
 * debug AutofillTestActivity component, honors cancellation, never logs field values,
 * AssistStructure contents or clipboard text, and never writes the clipboard.
 */
class SyntheticAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        var cancelled = false
        try {
            cancellationSignal.setOnCancelListener { cancelled = true }
        } catch (_: Throwable) {}
        try {
            val contexts = request.fillContexts
            val structure = contexts.lastOrNull()?.structure
            val component = structure?.activityComponent
            val allowed = component != null && component.packageName == packageName &&
                component.className == AutofillTestActivity::class.java.name
            if (!allowed) { callback.onSuccess(null); return }
            if (cancelled) { callback.onSuccess(null); return }
            val fields = collectFields(structure)
            if (fields.isEmpty()) { callback.onSuccess(null); return }
            val mode = SyntheticAutofillMode.read(this)
            val response = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                buildResponse(request, fields, mode, cancellationSignal)
            } else buildClassicOnly(fields, mode)
            if (cancelled) { callback.onSuccess(null); return }
            callback.onSuccess(response)
        } catch (_: Throwable) {
            callback.onFailure("Synthetic fill failed")
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    private data class Field(val id: AutofillId, val kind: Kind, val index: Int)
    private enum class Kind { USERNAME, PASSWORD, OTP, OTHER }

    private fun collectFields(structure: android.app.assist.AssistStructure): List<Field> {
        val out = ArrayList<Field>()
        for (w in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(w).rootViewNode ?: continue
            fun visit(node: android.app.assist.AssistStructure.ViewNode) {
                val id = node.autofillId
                if (id != null) {
                    val hints = node.autofillHints?.joinToString(" ")?.lowercase().orEmpty()
                    val hint = node.hint?.lowercase().orEmpty()
                    val inputType = node.inputType
                    val cls = inputType and android.text.InputType.TYPE_MASK_CLASS
                    val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
                    val kind = when {
                        hints.contains("password") || hint.contains("password") ||
                            (cls == android.text.InputType.TYPE_CLASS_TEXT &&
                                (variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                                    variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                                    variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) ||
                            (cls == android.text.InputType.TYPE_CLASS_NUMBER &&
                                variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD) -> Kind.PASSWORD
                        hints.contains("otp") || hint.contains("code") || hints.contains("one-time") -> Kind.OTP
                        hints.contains("username") || hints.contains("email") || hint.contains("username") || node.idEntry?.contains("username") == true -> Kind.USERNAME
                        else -> Kind.OTHER
                    }
                    if (kind != Kind.OTHER || node.autofillType == android.view.View.AUTOFILL_TYPE_TEXT)
                        out += Field(id, kind, out.size)
                }
                for (i in 0 until node.childCount) visit(node.getChildAt(i))
            }
            visit(root)
        }
        return out
    }

    private fun valueFor(field: Field): String = when (field.kind) {
        Kind.USERNAME -> "user@example.test"
        Kind.PASSWORD -> "synthetic-pass-123"
        Kind.OTP -> "482913"
        Kind.OTHER -> if (field.index == 0) "user@example.test" else "synthetic-value"
    }

    private fun remoteViews(title: String, subtitle: String): RemoteViews =
        RemoteViews(packageName, R.layout.autofill_dataset_row).apply {
            setTextViewText(R.id.autofill_row_title, title)
            setTextViewText(R.id.autofill_row_subtitle, subtitle)
        }

    private fun buildClassicOnly(fields: List<Field>, mode: String): FillResponse {
        val b = FillResponse.Builder()
        b.addDataset(classicDataset(fields, "Example Vault", "Synthetic credentials"))
        return b.build()
    }

    private fun classicDataset(fields: List<Field>, title: String, subtitle: String): Dataset {
        val rv = remoteViews(title, subtitle)
        return Dataset.Builder(rv).setId("synthetic_classic").apply {
            for (f in fields) setValue(f.id, AutofillValue.forText(valueFor(f)))
        }.build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildResponse(request: FillRequest, fields: List<Field>, mode: String, signal: CancellationSignal): FillResponse {
        val inlineReq = request.inlineSuggestionsRequest
        val specs = inlineReq?.inlinePresentationSpecs.orEmpty()
        val spec: InlinePresentationSpec? = specs.firstOrNull { spec ->
            try { UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1) } catch (_: Throwable) { false }
        }
        // Classic menu-only mode, or a provider that cannot use inline V1: menu path only.
        if (mode == SyntheticAutofillMode.CLASSIC || spec == null) return buildClassicOnly(fields, mode)

        val attribution = PendingIntent.getActivity(
            this, 0, Intent(this, SyntheticAutofillAuthActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun inline(title: String, subtitle: String, iconRes: Int, pinned: Boolean): InlinePresentation {
            val icon = Icon.createWithResource(this, iconRes)
            val content = InlineSuggestionUi.newContentBuilder(attribution)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setStartIcon(icon)
                .setContentDescription("$title $subtitle")
                .build()
            return InlinePresentation(content.slice, spec, pinned)
        }
        fun fillDataset(id: String, title: String, subtitle: String, iconRes: Int, pinned: Boolean, alt: Boolean): Dataset {
            val inline = inline(title, subtitle, iconRes, pinned)
            val rv = remoteViews(title, subtitle)
            val b = Dataset.Builder(rv).setId(id).setInlinePresentation(inline)
            for (f in fields) {
                val value = when (f.kind) {
                    Kind.USERNAME -> if (alt) "other@example.test" else "user@example.test"
                    Kind.PASSWORD -> if (alt) "synthetic-pass-456" else "synthetic-pass-123"
                    Kind.OTP -> if (alt) "900111" else "482913"
                    Kind.OTHER -> if (alt) "other" else "user@example.test"
                }
                b.setValue(f.id, AutofillValue.forText(value), rv, inline)
            }
            return b.build()
        }

        if (mode == SyntheticAutofillMode.AUTH) {
            SyntheticAuthState.ids = fields.map { it.id }.toTypedArray()
            SyntheticAuthState.values = fields.map { valueFor(it) }.toTypedArray()
            // Do NOT add NEW_TASK/CLEAR_TOP: startIntentSenderForResult must launch in the
            // form's task so the authentication result is delivered back to AutofillManager.
            val authIntent = Intent(this, SyntheticAutofillAuthActivity::class.java)
            // The platform must fill in authentication arguments, so this PendingIntent is mutable.
            val sender: IntentSender = PendingIntent.getActivity(
                this, 42, authIntent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            ).intentSender
            val rv = remoteViews("Example Vault", "Locked")
            val inline = inline("Example Vault", "Locked", android.R.drawable.ic_lock_lock, pinned = false)
            val b = Dataset.Builder(rv)
                .setId("synthetic_locked")
                .setInlinePresentation(inline)
                .setAuthentication(sender)
            for (f in fields) {
                b.setValue(f.id, AutofillValue.forText(valueFor(f)), rv, inline)
            }
            return FillResponse.Builder().addDataset(b.build()).build()
        }

        val b = FillResponse.Builder()
        if (mode == SyntheticAutofillMode.SINGLE) {
            b.addDataset(fillDataset("synthetic_single", "Example Vault", "Vault is locked",
                android.R.drawable.ic_lock_lock, pinned = false, alt = false))
            return b.build()
        }
        // Two account suggestions (left-aligned scroll row when they do not both fit).
        b.addDataset(fillDataset("synthetic_account_a", "user@example.test", "Example Vault",
            android.R.drawable.ic_lock_lock, pinned = false, alt = false))
        if (mode == SyntheticAutofillMode.PINNED) {
            b.addDataset(fillDataset("synthetic_pinned_action", "Example Vault", "Vault is locked",
                android.R.drawable.ic_lock_lock, pinned = true, alt = false))
        } else {
            b.addDataset(fillDataset("synthetic_account_b", "other@example.test", "Example Vault",
                android.R.drawable.ic_lock_lock, pinned = false, alt = true))
        }
        return b.build()
    }
}
