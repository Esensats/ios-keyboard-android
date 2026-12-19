package org.iosclone.keyboard.layout

import android.graphics.RectF

enum class OneHandedMode {
    NORMAL,
    LEFT_DOCKED,
    RIGHT_DOCKED
}

/**
 * Key geometry for one keyboard page.
 *
 * Proportions follow the iOS 26/27 iPhone keyboard (390 pt wide reference):
 * 6 pt key gaps, ~3.5 pt side margins, letter keys ~32.8 pt, shift/delete ~1.3×
 * a letter key, 123 and return ~2.45 key units, and a 46 pt bar under the keys
 * that holds the globe (or emoji) and dictation buttons. Wide screens (foldables,
 * tablets) get a narrower, centred key area or a split keyboard.
 */
class KeyboardLayout(
    val rows: List<List<KeyDefinition>>,
    val mode: KeyboardMode,
    val language: LanguageLayout
) {
    var oneHandedMode: OneHandedMode = OneHandedMode.NORMAL
    var returnKeyLabel: String = "return"

    /** Two halves pushed to the screen edges (wide screens only). */
    var split: Boolean = false

    /** Which arrangement of the language's keys this page uses (Kazakh dedicated row / compact). */
    var variant: LayoutVariant = LayoutVariant.DEFAULT

    /** Vertical gap between key rows, in dp (set by the view per device class). */
    var rowGapDp: Float = 11f

    /** Small "EN" style tag drawn on the space bar when several keyboards are added. */
    var spaceTag: String? = null

    /** Your own text on the space bar (Settings › Space Bar Text), or null. */
    var spaceText: String? = null

    /** Extra empty space left and right of the keys, in dp (Settings › Side Padding). */
    var extraSideDp: Float = 0f

    /** Height of the globe/mic bar under the keys, in dp (0 hides it, e.g. landscape phones). */
    var barHeightDp: Float = 46f

    /** Tablet / unfolded foldable (not a landscape phone): narrow the key area automatically. */
    var autoNarrow: Boolean = false
    /** Original Key Size (1.5.6): 6 dp gaps between keys on phones instead of 5. */
    var originalKeySize: Boolean = false
    /** Space between the space-bar row and the bar under the keys (Space Below the Keys). */
    var keysBottomPaddingDp: Float = 6f

    /** Fraction of the view width used by the key area (1 = full width). */
    var widthFraction: Float = 1f

    /** -1 = key area at the left edge, 0 = centred, 1 = right edge. */
    var horizontalBias: Float = 0f

    /** Which button sits at the bottom-left of the bar: GLOBE, EMOJI or null. */
    var barLeftKey: KeyType? = KeyType.GLOBE

    /** Show the dictation mic at the bottom-right of the bar. */
    var barShowsMic: Boolean = true
    /** The mic slot is the Translate key (Settings › Translate Button). */
    var micIsTranslate: Boolean = false
    /** The mic slot is the ⋮ Tools key (Settings › Tools Key). */
    var micIsTools: Boolean = false

    /** Show the "⋯" (Split / Full) button in the bar. */
    var barShowsLayoutMenu: Boolean = false

    // Chevron strip shown next to a one-handed keyboard; tapping it re-centres.
    val oneHandedSideButtonBounds: RectF = RectF()

    // Bar buttons
    val globeButtonBounds: RectF = RectF()
    val dictationButtonBounds: RectF = RectF()
    val layoutMenuButtonBounds: RectF = RectF()
    val globeKeyDefinition = KeyDefinition(code = -10, label = "🌐", keyType = KeyType.GLOBE, weight = 1.0f)
    val barEmojiKeyDefinition = KeyDefinition(code = -7, label = "🙂", keyType = KeyType.EMOJI, weight = 1.0f)
    val dictationKeyDefinition = KeyDefinition(code = -11, label = "🎙", keyType = KeyType.DICTATION, weight = 1.0f)
    val layoutMenuKeyDefinition = KeyDefinition(code = -12, label = "⋯", keyType = KeyType.LAYOUT_MENU, weight = 1.0f)

    /** Key area actually used by the keys (for drawing the one-handed chevron etc.). */
    val keyArea: RectF = RectF()

    /** Height of one key row after the last [measure], in px. */
    var rowHeight: Float = 0f
        private set

    // Spatial key matrix mapping characters to physical center coordinates
    val keyMatrix: MutableMap<Char, org.iosclone.keyboard.dictionary.KeyCenter> = mutableMapOf()

    /** The bar's left button, whichever it currently is. */
    val barLeftKeyDefinition: KeyDefinition
        get() = if (barLeftKey == KeyType.EMOJI) barEmojiKeyDefinition else globeKeyDefinition

    fun measure(
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        bottomInset: Float = 0f
    ) {
        keyMatrix.clear()
        globeButtonBounds.setEmpty()
        dictationButtonBounds.setEmpty()
        layoutMenuButtonBounds.setEmpty()
        oneHandedSideButtonBounds.setEmpty()
        if (rows.isEmpty() || viewWidth <= 0 || viewHeight <= 0) return

        val widthDp = viewWidth / density
        val wide = widthDp >= 600f

        // Gaps follow the width the keys actually get (Keyboard Width / one-handed), so a
        // narrowed keyboard keeps its keys as wide as possible instead of keeping phone gaps.
        val keyAreaDp = widthDp * (if (autoNarrow && wide) 1f else widthFraction.coerceIn(0.4f, 1f))
        val gap = when {
            keyAreaDp < 220f -> 3f
            keyAreaDp < 340f -> 4.5f
            keyAreaDp < 600f -> if (originalKeySize) 6f else 5f   // phones: wider keys (they read as too slim with 6)
            else -> 8f
        } * density
        val sideMargin = ((if (wide) 6f else 3.5f) + extraSideDp.coerceIn(0f, 160f)) * density
        val rowGap = rowGapDp * density
        val topPadding = 8f * density
        val keysBottomPadding = keysBottomPaddingDp * density
        val barHeight = barHeightDp * density

        // Key area (width %, auto-narrowing on wide screens, horizontal position)
        val autoFraction = if (autoNarrow && wide && !split && widthFraction >= 0.999f) {
            (maxOf(600f * density, viewWidth * 0.78f) / viewWidth).coerceAtMost(1f)
        } else widthFraction.coerceIn(0.4f, 1f)
        val areaWidth = if (split) viewWidth else viewWidth * autoFraction
        val areaLeft = (viewWidth - areaWidth) * ((horizontalBias.coerceIn(-1f, 1f) + 1f) / 2f)

        val keysBottom = viewHeight - bottomInset - barHeight - keysBottomPadding
        val numRows = rows.size
        val available = keysBottom - topPadding - rowGap * (numRows - 1)
        rowHeight = (available / numRows).coerceAtLeast(24f * density)

        // One-handed docking (phones only; split overrides it)
        var effLeft = areaLeft
        var effWidth = areaWidth
        if (!split) {
            val dockWidth = areaWidth * 0.84f
            when (oneHandedMode) {
                OneHandedMode.NORMAL -> Unit
                OneHandedMode.LEFT_DOCKED -> {
                    effWidth = dockWidth
                    oneHandedSideButtonBounds.set(areaLeft + dockWidth, topPadding, areaLeft + areaWidth, keysBottom)
                }
                OneHandedMode.RIGHT_DOCKED -> {
                    effLeft = areaLeft + areaWidth - dockWidth
                    effWidth = dockWidth
                    oneHandedSideButtonBounds.set(areaLeft, topPadding, effLeft, keysBottom)
                }
            }
        }
        keyArea.set(effLeft, topPadding, effLeft + effWidth, keysBottom)

        var y = topPadding
        val hasNumberRow = isNumberRow(rows.firstOrNull())
        if (split) {
            val halfWidth = minOf(viewWidth * 0.36f, 340f * density)
            val leftX = sideMargin
            val rightX = viewWidth - sideMargin - halfWidth
            for ((i, row) in rows.withIndex()) {
                if (row.isEmpty()) continue
                val type = logicalRowType(i, hasNumberRow)
                val cut = splitIndex(row, type)
                val leftKeys = row.subList(0, cut)
                val rightKeys = row.subList(cut, row.size)
                placeSplitHalf(leftKeys, type, leftX, y, halfWidth, gap, rowGap, alignRight = false)
                placeSplitHalf(rightKeys, type, rightX, y, halfWidth, gap, rowGap, alignRight = true)
                y += rowHeight + rowGap
            }
        } else {
            val rowWidth = effWidth - sideMargin * 2
            val x0 = effLeft + sideMargin
            // Width reference: the widest letter row (not the number row, not the bottom row).
            val widest = rows.dropLast(1)
                .filter { row -> !(hasNumberRow && row === rows.first()) }
                .filter { row -> row.any { it.keyType == KeyType.CHARACTER && it.label.length == 1 && it.label[0].isLetter() } }
                .maxOfOrNull { row -> row.count { it.keyType == KeyType.CHARACTER } } ?: 10
            val standardCols = maxOf(10, widest)
            val base = (rowWidth - gap * (standardCols - 1)) / standardCols
            for ((i, row) in rows.withIndex()) {
                if (row.isEmpty()) continue
                placeRow(row, logicalRowType(i, hasNumberRow), x0, y, rowWidth, base, gap, rowGap)
                y += rowHeight + rowGap
            }
        }

        // Bar under the keys: globe/emoji bottom-left, mic bottom-right, "⋯" in the middle.
        if (barHeight > 0f) {
            val cy = viewHeight - bottomInset - barHeight / 2f
            val touchW = 52f * density
            val touchH = barHeight
            val inset = (if (wide) 34f else 28f) * density
            val barLeft = if (split) 0f else areaLeft
            val barRight = if (split) viewWidth else areaLeft + areaWidth
            if (barLeftKey != null) {
                val cx = barLeft + inset
                globeButtonBounds.set(cx - touchW / 2, cy - touchH / 2, cx + touchW / 2, cy + touchH / 2)
            }
            if (barShowsMic) {
                val cx = barRight - inset
                dictationButtonBounds.set(cx - touchW / 2, cy - touchH / 2, cx + touchW / 2, cy + touchH / 2)
            }
            if (barShowsLayoutMenu) {
                val cx = (barLeft + barRight) / 2f
                layoutMenuButtonBounds.set(cx - touchW / 2, cy - touchH / 2, cx + touchW / 2, cy + touchH / 2)
            }
        }
        globeKeyDefinition.bounds.set(globeButtonBounds); globeKeyDefinition.touchBounds.set(globeButtonBounds)
        barEmojiKeyDefinition.bounds.set(globeButtonBounds); barEmojiKeyDefinition.touchBounds.set(globeButtonBounds)
        dictationKeyDefinition.bounds.set(dictationButtonBounds); dictationKeyDefinition.touchBounds.set(dictationButtonBounds)
        layoutMenuKeyDefinition.bounds.set(layoutMenuButtonBounds); layoutMenuKeyDefinition.touchBounds.set(layoutMenuButtonBounds)
    }

    private fun isNumberRow(row: List<KeyDefinition>?): Boolean =
        !row.isNullOrEmpty() && row.all { it.keyType == KeyType.CHARACTER && it.label.length == 1 && it.label[0].isDigit() }

    /**
     * Row roles: 1 = full-width key row, 2 = centred second letter row, 3 = shift/delete
     * row, 4 = bottom row. Four-row letter keyboards (Thai, dedicated Kazakh) put their
     * extra row above the standard top row.
     */
    private fun logicalRowType(index: Int, hasNumberRow: Boolean): Int {
        val last = rows.lastIndex
        if (index == last) return 4
        if (hasNumberRow && index == 0) return 1
        val row = rows[index]
        // The last letter row carries shift or delete.
        if (index == last - 1) {
            val first = row.firstOrNull()?.keyType
            val lastKey = row.lastOrNull()?.keyType
            return if (first == KeyType.CHARACTER && lastKey == KeyType.CHARACTER) 2 else 3
        }
        val shiftRow = rows.indexOfFirst { r -> r.firstOrNull()?.keyType == KeyType.SHIFT || r.lastOrNull()?.keyType == KeyType.DELETE }
        val secondLetterRow = if (shiftRow > 0) shiftRow - 1 else last - 2
        return if (index == secondLetterRow) 2 else 1
    }

    private fun placeRow(
        row: List<KeyDefinition>, type: Int, x0: Float, y: Float,
        rowWidth: Float, base: Float, gap: Float, rowGap: Float
    ) {
        when (type) {
            0, 1 -> {
                val n = row.size
                val w = (rowWidth - gap * (n - 1)) / n
                var x = x0
                for (k in row) { setKeyBounds(k, x, y, w, rowHeight, gap, rowGap); x += w + gap }
            }
            2 -> {
                val n = row.size
                val content = n * base + (n - 1) * gap
                if (content <= rowWidth + 0.5f) {
                    var x = x0 + (rowWidth - content) / 2f
                    for (k in row) { setKeyBounds(k, x, y, base, rowHeight, gap, rowGap); x += base + gap }
                } else {
                    placeRow(row, 1, x0, y, rowWidth, base, gap, rowGap)
                }
            }
            3 -> placeShiftRow(row, x0, y, rowWidth, base, gap, rowGap)
            else -> placeBottomRow(row, x0, y, rowWidth, base, gap, rowGap)
        }
    }

    /** Shift + letters + delete; letters keep the letter width and sit centred. */
    private fun placeShiftRow(row: List<KeyDefinition>, x0: Float, y: Float, rowWidth: Float, base: Float, gap: Float, rowGap: Float) {
        if (row.size < 3) { placeRow(row, 1, x0, y, rowWidth, base, gap, rowGap); return }
        if (row.first().keyType == KeyType.CHARACTER && row.last().keyType == KeyType.DELETE) { placeLettersAndDelete(row, x0, y, rowWidth, base, gap, rowGap); return }
        val left = row.first()
        val right = row.last()
        val middle = row.subList(1, row.size - 1)
        val modW = base * 1.3f + gap * 0.2f
        val n = middle.size
        val sideGap = gap * 1.6f
        val availMiddle = rowWidth - 2 * modW - 2 * sideGap
        // Few, wide keys (numbers/symbols page: . , ? ! ') stretch to fill like iOS.
        val keyW = if (n <= 6) (availMiddle - gap * (n - 1)) / n else minOf(base, (availMiddle - gap * (n - 1)) / n)
        val middleW = n * keyW + (n - 1) * gap
        setKeyBounds(left, x0, y, modW, rowHeight, gap, rowGap)
        var x = x0 + modW + (rowWidth - 2 * modW - middleW) / 2f
        for (k in middle) { setKeyBounds(k, x, y, keyW, rowHeight, gap, rowGap); x += keyW + gap }
        setKeyBounds(right, x0 + rowWidth - modW, y, modW, rowHeight, gap, rowGap)
    }

    /**
     * A row with no Shift (Arabic): the letters share the whole row next to ⌫, so they
     * are wider than the rows above (easier to hit), like iOS.
     */
    private fun placeLettersAndDelete(row: List<KeyDefinition>, x0: Float, y: Float, rowWidth: Float, base: Float, gap: Float, rowGap: Float) {
        val del = row.last()
        val letters = row.dropLast(1)
        val modW = base * 1.3f + gap * 0.2f
        val n = letters.size
        val keyW = (rowWidth - modW - gap * 1.6f - gap * (n - 1)) / n
        var x = x0
        for (k in letters) { setKeyBounds(k, x, y, keyW, rowHeight, gap, rowGap); x += keyW + gap }
        setKeyBounds(del, x0 + rowWidth - modW, y, modW, rowHeight, gap, rowGap)
    }

    /** Width of a bottom-row key in "key units" (1 unit = letter key + gap). */
    private fun bottomUnits(k: KeyDefinition, row: List<KeyDefinition>): Float? {
        // Extra keys (emoji / globe / mic) are as wide as the 123 key, like iOS; a little
        // narrower when there are two or more of them so the space bar stays wide.
        val extras = row.count { it.keyType == KeyType.EMOJI || it.keyType == KeyType.DICTATION || it.keyType == KeyType.GLOBE }
        val small = if (extras >= 2) 1.15f else 1.25f
        return when (k.keyType) {
            KeyType.SWITCH_NUMERIC, KeyType.SWITCH_ALPHA -> if (extras > 0) small else 2.45f
            KeyType.EMOJI, KeyType.DICTATION, KeyType.GLOBE -> small
            KeyType.RETURN -> 2.45f
            KeyType.SPACE -> null
            else -> 1f
        }
    }

    private fun placeBottomRow(row: List<KeyDefinition>, x0: Float, y: Float, rowWidth: Float, base: Float, gap: Float, rowGap: Float) {
        val unit = base + gap
        val widths = row.map { k -> bottomUnits(k, row)?.let { it * unit - gap } }
        val fixed = widths.filterNotNull().sum()
        val spaces = widths.count { it == null }
        val spaceW = if (spaces == 0) 0f else
            ((rowWidth - fixed - gap * (row.size - 1)) / spaces).coerceAtLeast(base * 2f)
        var x = x0
        for ((i, k) in row.withIndex()) {
            val w = widths[i] ?: spaceW
            setKeyBounds(k, x, y, w, rowHeight, gap, rowGap)
            x += w + gap
        }
    }

    /** Where a row is cut in two for the split keyboard. */
    private fun splitIndex(row: List<KeyDefinition>, type: Int): Int {
        if (type == 4) {
            val firstSpace = row.indexOfFirst { it.keyType == KeyType.SPACE }
            if (firstSpace >= 0) return (firstSpace + 1).coerceAtMost(row.size)
        }
        return (row.size + 1) / 2
    }

    private fun placeSplitHalf(
        keys: List<KeyDefinition>, type: Int, x0: Float, y: Float, halfWidth: Float,
        gap: Float, rowGap: Float, alignRight: Boolean
    ) {
        if (keys.isEmpty()) return
        val base = (halfWidth - gap * 4) / 5f
        val unit = base + gap
        val widths = keys.map { k ->
            when (k.keyType) {
                KeyType.SHIFT, KeyType.DELETE, KeyType.SWITCH_SYMBOL -> 1.3f * base
                KeyType.SWITCH_NUMERIC, KeyType.SWITCH_ALPHA, KeyType.EMOJI, KeyType.DICTATION, KeyType.GLOBE -> 1.25f * unit - gap
                KeyType.RETURN -> 2f * unit - gap
                KeyType.SPACE -> -1f
                else -> base
            }
        }
        val fixed = widths.filter { it >= 0 }.sum() + gap * (keys.size - 1)
        val spaceCount = widths.count { it < 0 }
        val spaceW = if (spaceCount == 0) 0f else ((halfWidth - fixed) / spaceCount).coerceAtLeast(base * 1.5f)
        var total = widths.sumOf { (if (it < 0) spaceW else it).toDouble() }.toFloat() + gap * (keys.size - 1)
        // Second letter row is indented half a key like the full keyboard.
        var indent = if (type == 2) base * 0.5f else 0f
        // Long rows (Arabic, Thai, Cyrillic: up to 7 keys a side) shrink to fit their half.
        var scale = 1f
        if (total + indent > halfWidth) {
            indent = 0f
            val gaps = gap * (keys.size - 1)
            scale = ((halfWidth - gaps) / (total - gaps)).coerceAtLeast(0.1f)
            total = halfWidth
        }
        var x = if (alignRight) x0 + halfWidth - total - indent else x0 + indent
        for ((i, k) in keys.withIndex()) {
            val w = (if (widths[i] < 0) spaceW else widths[i]) * scale
            setKeyBounds(k, x, y, w, rowHeight, gap, rowGap)
            x += w + gap
        }
    }

    private fun setKeyBounds(
        key: KeyDefinition,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        gapX: Float,
        gapY: Float
    ) {
        key.bounds.set(left, top, left + width, top + height)
        key.touchBounds.set(
            left - (gapX / 2f),
            top - (gapY / 2f),
            left + width + (gapX / 2f),
            top + height + (gapY / 2f)
        )
        if (key.keyType == KeyType.CHARACTER && key.label.length == 1) {
            val ch = key.label[0].lowercaseChar()
            val center = org.iosclone.keyboard.dictionary.KeyCenter(left + (width / 2f), top + (height / 2f))
            keyMatrix[ch] = center
            // Kazakh long-press letters sit on their parent key for glide typing: their
            // paths use the parent key's position. Other keyboards keep only their real
            // keys in the matrix (test/typo neighbour lookups rely on that).
            if (language == LanguageLayout.KAZAKH) {
                for (a in key.accents) {
                    if (a.length == 1 && a[0].isLetter()) {
                        val ac = a[0].lowercaseChar()
                        if (ac !in keyMatrix) keyMatrix[ac] = center
                    }
                }
            }
        }
    }

    /**
     * The period / comma keys beside the space bar: the space bar wins the half of them
     * nearest to it. Space is typed far more often, and thumbs aiming at it land on the
     * small keys next to it ("the.vertical" instead of "the vertical").
     */
    private fun spaceWins(row: List<KeyDefinition>, key: KeyDefinition, x: Float): KeyDefinition {
        if (key.keyType != KeyType.CHARACTER || (key.label != "." && key.label != ",")) return key
        val i = row.indexOf(key)
        val space = row.getOrNull(i + 1)?.takeIf { it.keyType == KeyType.SPACE }
            ?: row.getOrNull(i - 1)?.takeIf { it.keyType == KeyType.SPACE } ?: return key
        val b = key.bounds
        val share = 0.45f
        return if (space.bounds.left >= b.right) { if (x > b.right - b.width() * share) space else key }
        else { if (x < b.left + b.width() * share) space else key }
    }

    fun findKeyAt(x: Float, y: Float): KeyDefinition? {
        if (globeButtonBounds.contains(x, y)) return barLeftKeyDefinition
        if (dictationButtonBounds.contains(x, y)) return dictationKeyDefinition
        if (layoutMenuButtonBounds.contains(x, y)) return layoutMenuKeyDefinition
        for (row in rows) {
            for (key in row) {
                if (key.touchBounds.contains(x, y)) return spaceWins(row, key, x)
            }
        }
        // Outside every key (the keyboard's outer edges, beside the shorter rows): the
        // nearest key within about half a key, so a small keyboard still catches the tap.
        var best: KeyDefinition? = null
        var bestD = Float.MAX_VALUE
        for (row in rows) for (key in row) {
            val b = key.bounds
            if (b.isEmpty) continue
            val dx = maxOf(b.left - x, 0f, x - b.right)
            val dy = maxOf(b.top - y, 0f, y - b.bottom)
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = key }
        }
        val reach = (rowHeight * 0.6f).coerceAtLeast(12f)
        return best?.takeIf { bestD <= reach * reach }
    }
}
