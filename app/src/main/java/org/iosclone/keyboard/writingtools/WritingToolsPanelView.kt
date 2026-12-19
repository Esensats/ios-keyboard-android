package org.iosclone.keyboard.writingtools

import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.theme.ThemeColors
import org.iosclone.keyboard.view.GlassUi
import org.iosclone.keyboard.view.SiriOrbView

/**
 * Writing Tools as its own page inside the keyboard (replaces the keys, like the
 * clipboard). Layout follows iOS: a "Describe your change" field, big Proofread /
 * Rewrite tiles, then tone and format lists. Results show in a card with Try Again,
 * Copy and Replace. Without a Gemini key it offers setup or basic on-device tools.
 *
 * Network work only runs on a tap; the spinner animation runs only while waiting.
 */
class WritingToolsPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Tool(val title: String, val icon: String, val task: WritingToolsTask) {
        PROOFREAD("Proofread", "ic_wt_proofread", WritingToolsTask.PROOFREAD),
        REWRITE("Rewrite", "ic_wt_rewrite", WritingToolsTask.REWRITE),
        FRIENDLY("Friendly", "ic_wt_friendly", WritingToolsTask.FRIENDLY),
        PROFESSIONAL("Professional", "ic_wt_professional", WritingToolsTask.PROFESSIONAL),
        CONCISE("Concise", "ic_wt_concise", WritingToolsTask.CONCISE),
        SUMMARY("Summary", "ic_wt_summary", WritingToolsTask.SUMMARY),
        KEY_POINTS("Key Points", "ic_wt_keypoints", WritingToolsTask.KEY_POINTS),
        LIST("List", "ic_wt_list", WritingToolsTask.LIST),
        TABLE("Table", "ic_wt_table", WritingToolsTask.TABLE),
        CUSTOM("Your Change", "ic_wt_compose", WritingToolsTask.CUSTOM)
    }

    /** Replace the source text with the result. */
    var onReplace: ((String) -> Unit)? = null
    var onClose: (() -> Unit)? = null
    /** The describe field was tapped: the host shows the keys and routes typing here. */
    var onDescribeRequested: (() -> Unit)? = null

    private val prefs = KeyboardPreferences(context)
    private val client = GeminiWritingToolsClient(context)
    /** The keyboard's spell checker, used by offline Proofread. */
    var speller: ((String, List<String>) -> String?)? = null
    private val local by lazy { WritingToolsEngine(speller) }
    private var scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var job: Job? = null
    private var spin: ValueAnimator? = null

    private var theme: ThemeColors = ThemeColors.Light
    private val ui = GlassUi(context, theme)
    private val header = LinearLayout(context)
    private val body = FrameLayout(context)

    private var sourceText = ""
    private var lastTool: Tool? = null
    private var lastResult = ""
    private var offline = false

    /** Text typed into "Describe your change". */
    var instruction = ""
        private set
    var isDescribing = false
        private set

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(ui.dp(16f), ui.dp(10f), ui.dp(12f), ui.dp(6f))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(56f)))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun applyTheme(t: ThemeColors) {
        theme = t
        ui.theme = t
        showMenu()
    }

    /** Opens the page for [text] (the selection, or the text before the cursor). */
    fun open(text: String) {
        sourceText = text
        instruction = ""
        isDescribing = false
        lastTool = null
        offline = !prefs.aiConfigured && prefs.writingToolsSetupDeclined
        if (!prefs.aiConfigured && !offline) showSetup() else showMenu()
    }

    fun close() {
        cancelWork()
        isDescribing = false
    }

    override fun onDetachedFromWindow() {
        cancelWork()
        scope.cancel()
        scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        super.onDetachedFromWindow()
    }

    private fun cancelWork() {
        job?.cancel(); job = null
        spin?.cancel(); spin = null
    }

    // ---------------------------------------------------------------- header

    private fun buildHeader(title: String, back: Boolean = false) {
        header.removeAllViews()
        if (back) {
            header.addView(ui.circleButton("ic_chevron_right", "Back") { cancelWork(); showMenu() }.apply {
                rotation = 180f
                (layoutParams as LayoutParams).apply { marginStart = 0; marginEnd = ui.dp(10f) }
            })
        } else {
            header.addView(SiriOrbView(context).apply { setTheme(theme.isDark) }, LayoutParams(ui.dp(28f), ui.dp(28f)).apply {
                marginEnd = ui.dp(10f)
            })
        }
        header.addView(ui.text(title, 19f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(ui.circleButton("ic_xmark", "Close") { cancelWork(); onClose?.invoke() })
    }

    // ---------------------------------------------------------------- menu

    private fun describeField(): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(14f), 0, ui.dp(6f), 0)
        background = ui.card(22f)
        addView(ImageView(context).apply {
            setImageDrawable(ui.icon("ic_wt_compose")); setColorFilter(theme.textSecondary)
            layoutParams = LayoutParams(ui.dp(18f), ui.dp(18f)).apply { marginEnd = ui.dp(9f) }
        })
        val label = if (instruction.isEmpty()) org.iosclone.keyboard.i18n.tr("Describe your change") else instruction
        addView(ui.text(if (isDescribing) "$label|" else label, 16f,
            if (instruction.isEmpty()) theme.textSecondary else theme.textPrimary).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.START
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (instruction.isNotBlank()) {
            addView(ImageView(context).apply {
                setImageDrawable(ui.icon("ic_arrow_up")); setColorFilter(theme.returnKeyText)
                val p = ui.dp(6f); setPadding(p, p, p, p)
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(theme.accentBlue)
                }
                contentDescription = "Apply"
                layoutParams = LayoutParams(ui.dp(32f), ui.dp(32f))
                setOnClickListener { submitInstruction() }
            })
        }
        isClickable = true
        setOnClickListener { if (!isDescribing) onDescribeRequested?.invoke() }
    }

    /** Compact view while typing the instruction (keys are shown below by the host). */
    fun beginDescribe() {
        isDescribing = true
        body.removeAllViews()
        buildHeader("Writing Tools")
        body.addView(describeField(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(44f)).apply {
            setMargins(ui.dp(12f), ui.dp(2f), ui.dp(12f), 0)
        })
    }

    fun appendInstruction(s: String) { instruction += s; beginDescribe() }
    fun deleteInstructionChar() { if (instruction.isNotEmpty()) instruction = instruction.dropLast(1); beginDescribe() }

    fun endDescribe() {
        isDescribing = false
        showMenu()
    }

    /** Return key / arrow: run the custom change (or compose when there is no text yet). */
    fun submitInstruction() {
        if (instruction.isBlank()) return
        isDescribing = false
        run(Tool.CUSTOM)
    }

    fun showMenu() {
        cancelWork()
        buildHeader("Writing Tools")
        body.removeAllViews()
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(ui.dp(12f), ui.dp(2f), ui.dp(12f), ui.dp(12f))
        }
        content.addView(describeField(), LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(44f)))

        if (sourceText.isBlank()) {
            content.addView(ui.text("Type or select some text first, or describe what to write above.", 14f, theme.textSecondary).apply {
                setPadding(ui.dp(6f), ui.dp(14f), ui.dp(6f), 0)
            })
        } else {
            val big = LinearLayout(context).apply { orientation = HORIZONTAL }
            for ((i, tool) in listOf(Tool.PROOFREAD, Tool.REWRITE).withIndex()) {
                big.addView(tile(tool), LayoutParams(0, ui.dp(60f), 1f).apply { if (i == 0) marginEnd = ui.dp(10f) })
            }
            content.addView(big, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(10f) })
            content.addView(group(listOf(Tool.FRIENDLY, Tool.PROFESSIONAL, Tool.CONCISE)), groupLp())
            content.addView(group(listOf(Tool.SUMMARY, Tool.KEY_POINTS, Tool.LIST, Tool.TABLE)), groupLp())
        }
        if (offline) {
            content.addView(ui.text("Basic on-device mode · set up an AI service for full results", 12.5f, theme.textSecondary).apply {
                gravity = Gravity.CENTER; setPadding(0, ui.dp(12f), 0, 0)
                setOnClickListener { showSetup() }
            })
        }
        body.addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        })
    }

    private fun groupLp() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(12f) }

    private fun tile(tool: Tool) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        background = ui.card(18f)
        addView(ui.badge(tool.icon, theme.accentBlue, 30f))
        addView(ui.text(tool.title, 16f, bold = true).apply { setPadding(ui.dp(10f), 0, 0, 0) })
        isClickable = true
        contentDescription = tool.title
        setOnClickListener { run(tool) }
    }

    private fun group(tools: List<Tool>) = LinearLayout(context).apply {
        orientation = VERTICAL
        background = ui.rounded(ui.cardColor(), 18f, ui.hairline())
        clipToOutline = true
        tools.forEachIndexed { i, tool ->
            addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(12f), 0, ui.dp(12f), 0)
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(ui.pressColor()), null, android.graphics.drawable.ColorDrawable(Color.WHITE))
                addView(ui.badge(tool.icon, theme.textPrimary, 28f))
                addView(ui.text(tool.title, 16f).apply { setPadding(ui.dp(12f), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageView(context).apply {
                    setImageDrawable(ui.icon("ic_chevron_right")); setColorFilter(theme.textSecondary)
                    layoutParams = LayoutParams(ui.dp(16f), ui.dp(16f))
                })
                isClickable = true
                contentDescription = tool.title
                setOnClickListener { run(tool) }
            }, LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(46f)))
            if (i < tools.lastIndex) addView(ui.separator(52f))
        }
    }

    // ---------------------------------------------------------------- running

    fun run(tool: Tool) {
        cancelWork()
        lastTool = tool
        showLoading(tool)
        val text = sourceText
        val instr = instruction
        job = scope.launch {
            val result: Result<String> = if (offline || !prefs.aiConfigured) {
                withContext(Dispatchers.Default) { runCatching { runLocal(tool, text, instr) } }
            } else {
                val task = if (tool == Tool.CUSTOM && text.isBlank()) WritingToolsTask.COMPOSE else tool.task
                if (prefs.aiProvider == "custom") client.executeCustom(
                    prefs.customAiBaseUrl, prefs.customAiKey, prefs.customAiModel, task, text, instr,
                    prefs.customAiRequestOptions()
                )
                else client.executeTask(prefs.geminiApiKey, prefs.geminiModel, task, text, instr)
            }
            spin?.cancel()
            result.fold(
                onSuccess = { if (it.isBlank()) showError(RuntimeException("No text came back — try again.")) else showResult(tool, it) },
                onFailure = { showError(it) }
            )
        }
    }

    private fun runLocal(tool: Tool, text: String, instr: String): String = when (tool) {
        Tool.PROOFREAD -> local.proofread(text).correctedText
        Tool.REWRITE, Tool.FRIENDLY -> local.rewrite(text, WritingToolsEngine.Tone.FRIENDLY)
        Tool.PROFESSIONAL -> local.rewrite(text, WritingToolsEngine.Tone.PROFESSIONAL)
        Tool.CONCISE -> local.rewrite(text, WritingToolsEngine.Tone.CONCISE)
        Tool.SUMMARY -> local.summarize(text, WritingToolsEngine.SummaryStyle.TLDR)
        Tool.KEY_POINTS -> local.summarize(text, WritingToolsEngine.SummaryStyle.KEY_POINTS)
        Tool.LIST -> local.formatList(text)
        Tool.TABLE -> local.formatTable(text)
        Tool.CUSTOM -> if (text.isBlank()) local.composeText(instr) else local.customTransform(text, instr)
    }

    private fun showLoading(tool: Tool) {
        buildHeader(tool.title, back = true)
        body.removeAllViews()
        val box = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER }
        val orb = SiriOrbView(context).apply { setTheme(theme.isDark) }
        box.addView(orb, LayoutParams(ui.dp(46f), ui.dp(46f)))
        box.addView(ui.text("Working on it…", 16f, theme.textSecondary).apply { setPadding(0, ui.dp(12f), 0, 0) })
        body.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        spin = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 1400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { orb.rotation = it.animatedValue as Float }
            start()
        }
    }

    private fun showResult(tool: Tool, result: String) {
        lastResult = result
        buildHeader(tool.title, back = true)
        body.removeAllViews()
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(ui.dp(12f), ui.dp(2f), ui.dp(12f), ui.dp(10f))
        }
        val card = ScrollView(context).apply {
            background = ui.rounded(ui.cardColor(), 18f, ui.hairline())
            isVerticalScrollBarEnabled = false
            addView(ui.text(result, 16f).apply {
                setTextIsSelectable(false)
                setLineSpacing(0f, 1.18f)
                setPadding(ui.dp(16f), ui.dp(14f), ui.dp(16f), ui.dp(14f))
            })
        }
        col.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val actions = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(ui.pill("Try Again", "ic_retry") { run(tool) }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)))
        actions.addView(ui.pill("Copy", "ic_copy") { copy(result) }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)).apply { marginStart = ui.dp(8f) })
        actions.addView(View(context), LayoutParams(0, 1, 1f))
        actions.addView(ui.pill("Replace", filled = true) { onReplace?.invoke(result) }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)))
        col.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(10f) })
        body.addView(col)
    }

    private fun showError(e: Throwable) {
        val missingKey = e is GeminiWritingToolsClient.MissingApiKeyException
        buildHeader(lastTool?.title ?: "Writing Tools", back = true)
        body.removeAllViews()
        val box = LinearLayout(context).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER
            setPadding(ui.dp(28f), 0, ui.dp(28f), 0)
        }
        box.addView(ui.text("Couldn’t finish that", 17f, bold = true))
        box.addView(ui.text(friendly(e), 14f, theme.textSecondary).apply {
            gravity = Gravity.CENTER; setPadding(0, ui.dp(6f), 0, ui.dp(16f))
        })
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        if (missingKey) row.addView(ui.pill("Set Up", filled = true) { showSetup() }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)))
        else lastTool?.let { t -> row.addView(ui.pill("Try Again", "ic_retry", filled = true) { run(t) }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f))) }
        row.addView(ui.pill("Use On-Device") { offline = true; lastTool?.let { run(it) } ?: showMenu() },
            LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)).apply { marginStart = ui.dp(8f) })
        box.addView(row)
        val diagnostics = AiDiagnostics.from(e, prefs.aiSensitiveValues())?.takeIf { it.format().isNotBlank() }
        if (diagnostics != null) {
            val detailsText = diagnostics.format()
            val toggle = ui.text("Show Details", 14f, theme.accentBlue).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(8f), ui.dp(12f), ui.dp(8f), 0)
                isClickable = true
            }
            val detailsBox = LinearLayout(context).apply {
                orientation = VERTICAL
                visibility = View.GONE
                background = ui.rounded(ui.cardColor(), 12f, ui.hairline())
                setPadding(ui.dp(12f), ui.dp(10f), ui.dp(12f), ui.dp(8f))
            }
            val bodyText = ui.text(detailsText, 12f, theme.textSecondary).apply {
                setTextIsSelectable(true)
                typeface = android.graphics.Typeface.MONOSPACE
                setLineSpacing(0f, 1.15f)
            }
            detailsBox.addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(bodyText)
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val copyDetails = ui.text("Copy Details", 13f, theme.accentBlue).apply {
                setPadding(0, ui.dp(8f), 0, 0)
                isClickable = true
                setOnClickListener { copyText("AI error details", detailsText) }
            }
            detailsBox.addView(copyDetails)
            var expanded = false
            toggle.setOnClickListener {
                expanded = !expanded
                detailsBox.visibility = if (expanded) View.VISIBLE else View.GONE
                toggle.text = org.iosclone.keyboard.i18n.tr(if (expanded) "Hide Details" else "Show Details")
            }
            box.addView(toggle)
            box.addView(detailsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = ui.dp(4f)
            })
        }
        body.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** Tests / screenshots: the error card for [e] after [tool]. */
    fun showErrorForTest(tool: Tool, e: Throwable) { lastTool = tool; showError(e) }

    /** Tests: every text on the panel right now. */
    fun textsForTest(): List<String> {
        val out = ArrayList<String>()
        fun walk(v: android.view.View) {
            if (v.visibility != android.view.View.VISIBLE) return
            if (v is android.widget.TextView) out += v.text.toString()
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(this); return out
    }

    /** Never a raw HTTP body: every AI error becomes a short message (AiErrors). */
    private fun friendly(e: Throwable): String = AiErrors.message(e)

    // ---------------------------------------------------------------- setup

    fun showSetup() {
        cancelWork()
        buildHeader("Writing Tools")
        body.removeAllViews()
        val col = LinearLayout(context).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(24f), ui.dp(6f), ui.dp(24f), ui.dp(10f))
        }
        col.addView(SiriOrbView(context).apply { setTheme(theme.isDark) }, LayoutParams(ui.dp(48f), ui.dp(48f)))
        col.addView(ui.text("Set Up Writing Tools", 18f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(10f), 0, ui.dp(4f)) })
        col.addView(ui.text("Proofread, rewrite and summarize with AI. Get a free Gemini key, copy it, then tap Paste Key. Keys from OpenAI, Groq and OpenRouter work too.",
            14f, theme.textSecondary).apply { gravity = Gravity.CENTER })
        val status = ui.text("", 13f, theme.accentBlue).apply { setPadding(0, ui.dp(6f), 0, 0); gravity = Gravity.CENTER }
        col.addView(status)
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, ui.dp(12f), 0, 0) }
        row.addView(ui.pill("Get Free Key") {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)))
        row.addView(ui.pill("Paste Key", filled = true) {
            val key = pastedKey()
            if (key == null) {
                status.text = org.iosclone.keyboard.i18n.tr("Copy your API key first (Gemini, OpenAI, Groq or OpenRouter).")
            } else {
                useKey(key)
                prefs.writingToolsSetupDeclined = false
                offline = false
                showMenu()
            }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(40f)).apply { marginStart = ui.dp(8f) })
        col.addView(row)
        col.addView(ui.text("More services (Ollama, LM Studio, Mistral…)", 14f, theme.accentBlue).apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(14f), 0, 0)
            setOnClickListener {
                try {
                    context.startActivity(Intent(context, org.iosclone.keyboard.settings.SettingsActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {}
            }
        })
        col.addView(ui.text("Use basic on-device tools instead", 14f, theme.accentBlue).apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(14f), 0, 0)
            setOnClickListener { offline = true; prefs.writingToolsSetupDeclined = true; showMenu() }
        })
        body.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(col) })
    }

    private fun pastedKey(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val txt = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim() ?: return null
        return txt.takeIf { keyService(it) != null }
    }

    /** Sets Writing Tools up for whichever service the pasted key belongs to. */
    private fun useKey(key: String) {
        val service = keyService(key) ?: return
        if (service == "gemini") {
            prefs.geminiApiKey = key
            prefs.aiProvider = "gemini"
        } else {
            val p = AiPresets.byId(service)
            // A key and headers belong to one service: don't carry them to another.
            if (prefs.aiProvider != "custom" || prefs.aiPreset != p.id) prefs.clearCustomAiCredentials()
            prefs.customAiBaseUrl = p.baseUrl
            prefs.customAiModel = p.model
            prefs.customAiKey = key
            prefs.aiPreset = p.id
            prefs.aiProvider = "custom"
        }
    }

    companion object {
        /** Which service a pasted API key is for, from its well-known prefix. */
        fun keyService(key: String): String? {
            if (key.length !in 30..200 || key.any { it.isWhitespace() }) return null
            return when {
                key.startsWith("AIza") && key.length <= 64 -> "gemini"
                key.startsWith("sk-ant-") -> null
                key.startsWith("sk-or-") -> "openrouter"
                key.startsWith("gsk_") -> "groq"
                key.startsWith("sk-") -> "openai"
                else -> null
            }
        }
    }

    private fun copy(text: String) = copyText("Writing Tools", text)

    private fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }
}
