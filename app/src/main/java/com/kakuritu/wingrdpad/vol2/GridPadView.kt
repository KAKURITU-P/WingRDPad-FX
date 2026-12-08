package com.kakuritu.wingrdpad.vol2

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Vol.2 generic pad prototype (native).
 *
 * Grid: 20 columns x 23 rows, origin at the top-left.
 * The top row (y = 0) is the system row; the remaining 22 x 20 area is the
 * freely placeable canvas. Editing (add / move / delete / assign) is only
 * available in settings mode.
 */
class GridPadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class CompType { KEY, TRACKPAD, TRACKPAD_SCROLL }

    data class Entry(var kind: String, var value: String)

    data class Comp(
        var type: CompType,
        var label: String,
        var x: Int,
        var y: Int,
        var w: Int,
        var h: Int,
        val entries: MutableList<Entry> = mutableListOf(),
    )

    private data class PaletteDef(
        val type: CompType,
        val label: String,
        val sub: String,
        val w: Int,
        val h: Int,
    )

    companion object {
        private const val COLS = 20
        private const val ROWS = 23
        private const val PREFS = "vol2_prototype"
        private const val KEY_STATE = "state_v1"
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Int): Float = v * density
    private fun dpF(v: Float): Float = v * density

    private var settingsMode = false
    private var paletteOpen = false
    private var paletteScroll = 0f

    private var layouts: LinkedHashMap<String, MutableList<Comp>> = LinkedHashMap()
    private var activeLayout: String = "既定"
    private var components: MutableList<Comp> = mutableListOf()

    private var pressedComp: Comp? = null

    private var dragComp: Comp? = null
    private var dragOrigX = 0
    private var dragOrigY = 0
    private var dragCellDx = 0
    private var dragCellDy = 0
    private var dragGrabPxX = 0f
    private var dragGrabPxY = 0f
    private var dragVisualX = 0f
    private var dragVisualY = 0f
    private var dragOverAdd = false

    private var addDef: PaletteDef? = null
    private var addPointerX = 0f
    private var addPointerY = 0f
    private var paletteScrollDrag = false
    private var paletteLastY = 0f

    private val paletteDefs: List<PaletteDef> = buildList {
        add(PaletteDef(CompType.TRACKPAD, "トラックパッド", "縦12 × 横16（下2行: 左右クリック各 横8）", 16, 12))
        add(PaletteDef(CompType.TRACKPAD_SCROLL, "トラックパッド＋スクロール帯", "縦12 × 横20（右端 幅4の帯＋下2行クリック各 横8）", 20, 12))
        val baseSizes = listOf(
            1 to 1, 1 to 2, 1 to 4, 1 to 5, 1 to 10,
            2 to 1, 2 to 2, 2 to 4, 2 to 5, 2 to 10,
            3 to 1, 3 to 2, 3 to 4, 3 to 5, 3 to 10,
        )
        for ((h, w) in baseSizes) {
            add(PaletteDef(CompType.KEY, "キー", "縦${h * 2} × 横${w * 2}", w * 2, h * 2))
        }
    }

    private val systemKeyOptions = listOf(
        "Enter", "Space", "Esc", "Tab", "Backspace", "Delete",
        "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
        "↑", "↓", "←", "→", "PageUp", "PageDown", "Home", "End",
        "Ctrl", "Shift", "Alt", "左クリック", "右クリック", "ホイール上", "ホイール下",
    )

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(26, 27, 42, 58)
    }
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1).coerceAtLeast(1f)
        color = Color.argb(120, 3, 161, 252)
        pathEffect = DashPathEffect(floatArrayOf(dp(6).coerceAtLeast(4f), dp(5).coerceAtLeast(3f)), 0f)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2).coerceAtLeast(1.5f)
        color = Color.rgb(51, 64, 79)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val tmpRect = RectF()

    init {
        loadStateOrDefault()
    }

    // ---------- geometry helpers ----------

    private fun cellW() = width / COLS.toFloat()
    private fun cellH() = height / ROWS.toFloat()
    private fun topBarHeight() = cellH()

    private fun presetRect() = RectF(cellW(), 0f, 9 * cellW(), cellH())
    private fun editRect() = RectF(9 * cellW(), 0f, 12 * cellW(), cellH())
    private fun addRect() = RectF(12 * cellW(), 0f, 15 * cellW(), cellH())
    private fun settingsRect() = RectF(15 * cellW(), 0f, width.toFloat(), cellH())

    private fun paletteRect(): RectF {
        val left = width * 0.54f
        return RectF(left, cellH(), width.toFloat(), height.toFloat())
    }

    private fun cellX(px: Float) = floor(px / cellW()).toInt().coerceIn(0, COLS - 1)
    private fun cellY(py: Float) = floor(py / cellH()).toInt().coerceIn(0, ROWS - 1)

    private fun clampInt(v: Int, lo: Int, hi: Int) = max(lo, min(hi, v))

    private fun overlaps(a: Comp, b: Comp): Boolean =
        a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y

    private fun isValid(x: Int, y: Int, w: Int, h: Int, ignore: Comp?): Boolean {
        if (x < 0 || y < 1 || x + w > COLS || y + h > ROWS) return false
        val probe = Comp(CompType.KEY, "", x, y, w, h)
        return components.all { it === ignore || !overlaps(probe, it) }
    }

    private fun findNearestValid(origX: Int, origY: Int, w: Int, h: Int, ignore: Comp?): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (yy in 1..(ROWS - h)) {
            for (xx in 0..(COLS - w)) {
                if (!isValid(xx, yy, w, h, ignore)) continue
                val dist = abs(xx - origX) + abs(yy - origY)
                if (dist < bestDist) {
                    bestDist = dist
                    best = xx to yy
                    if (dist == 0) return best
                }
            }
        }
        return best
    }

    private fun cloneComp(c: Comp): Comp =
        Comp(c.type, c.label, c.x, c.y, c.w, c.h, c.entries.map { Entry(it.kind, it.value) }.toMutableList())

    private fun cloneComponents(list: List<Comp>): MutableList<Comp> =
        list.map { cloneComp(it) }.toMutableList()

    // ---------- state / persistence ----------

    private fun defaultComponents(): MutableList<Comp> = mutableListOf(
        Comp(CompType.KEY, "ESC", 0, 1, 4, 2),
        Comp(CompType.KEY, "A", 4, 1, 4, 4),
        Comp(CompType.KEY, "B", 8, 1, 4, 4),
        Comp(CompType.KEY, "C", 12, 1, 4, 4),
        Comp(CompType.KEY, "D", 16, 1, 4, 4),
        Comp(CompType.KEY, "Enter", 0, 5, 20, 2),
        Comp(CompType.KEY, "Space", 0, 7, 20, 2),
        Comp(CompType.KEY, "↑", 12, 9, 2, 2),
        Comp(CompType.KEY, "↓", 14, 9, 2, 2),
        Comp(CompType.KEY, "←", 16, 9, 2, 2),
        Comp(CompType.KEY, "→", 18, 9, 2, 2),
        Comp(CompType.TRACKPAD_SCROLL, "TRACKPAD", 0, 11, 20, 12),
    )

    private fun loadStateOrDefault() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_STATE, null)
        if (raw != null) {
            try {
                val root = JSONObject(raw)
                val obj = root.optJSONObject("layouts") ?: JSONObject()
                val loaded = LinkedHashMap<String, MutableList<Comp>>()
                val names = obj.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    val arr = obj.optJSONArray(name) ?: JSONArray()
                    val list = mutableListOf<Comp>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val type = when (o.optString("type")) {
                            "trackpad" -> CompType.TRACKPAD
                            "trackpad-scroll" -> CompType.TRACKPAD_SCROLL
                            else -> CompType.KEY
                        }
                        val comp = Comp(
                            type,
                            o.optString("label", "キー"),
                            o.optInt("x"), o.optInt("y"), o.optInt("w", 2), o.optInt("h", 2),
                        )
                        val entries = o.optJSONArray("entries")
                        if (entries != null) {
                            for (j in 0 until entries.length()) {
                                val e = entries.optJSONObject(j) ?: continue
                                comp.entries.add(Entry(e.optString("kind"), e.optString("value")))
                            }
                        }
                        if (comp.w > 0 && comp.h > 0) list.add(comp)
                    }
                    if (list.isNotEmpty()) loaded[name] = list
                }
                if (loaded.isNotEmpty()) {
                    layouts = loaded
                    val savedActive = root.optString("active", "")
                    activeLayout = if (loaded.containsKey(savedActive)) savedActive else loaded.keys.first()
                    components = cloneComponents(layouts.getValue(activeLayout))
                    return
                }
            } catch (_: Exception) {
            }
        }
        layouts = linkedMapOf("既定" to defaultComponents())
        activeLayout = "既定"
        components = cloneComponents(layouts.getValue(activeLayout))
    }

    private fun saveState() {
        try {
            val layoutsObj = JSONObject()
            for ((name, list) in layouts) {
                val arr = JSONArray()
                for (c in list) {
                    val o = JSONObject()
                    o.put("type", when (c.type) {
                        CompType.KEY -> "key"
                        CompType.TRACKPAD -> "trackpad"
                        CompType.TRACKPAD_SCROLL -> "trackpad-scroll"
                    })
                    o.put("label", c.label)
                    o.put("x", c.x); o.put("y", c.y); o.put("w", c.w); o.put("h", c.h)
                    val entries = JSONArray()
                    for (e in c.entries) {
                        entries.put(JSONObject().apply {
                            put("kind", e.kind)
                            put("value", e.value)
                        })
                    }
                    o.put("entries", entries)
                    arr.put(o)
                }
                layoutsObj.put(name, arr)
            }
            val root = JSONObject().apply {
                put("layouts", layoutsObj)
                put("active", activeLayout)
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_STATE, root.toString()).apply()
        } catch (_: Exception) {
        }
    }

    // ---------- drawing ----------

    private fun drawCentered(canvas: Canvas, text: String, cx: Float, cy: Float, paint: Paint, maxWidth: Float) {
        if (text.isEmpty()) return
        val savedSize = paint.textSize
        var size = savedSize
        while (size > dp(8) && paint.measureText(text) > maxWidth) {
            size -= dp(1)
            paint.textSize = size
        }
        canvas.drawText(text, cx, cy - (paint.descent() + paint.ascent()) / 2f, paint)
        paint.textSize = savedSize
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cw = cellW()
        val ch = cellH()
        if (cw <= 0f || ch <= 0f) return

        canvas.drawColor(Color.rgb(237, 242, 247))

        // fine grid
        gridPaint.strokeWidth = 1f
        var x = cw
        while (x < width) {
            canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
            x += cw
        }
        var y = ch
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
            y += ch
        }

        drawTopBar(canvas)
        drawPalette(canvas)

        for (comp in components) {
            if (comp === dragComp) continue
            drawComp(canvas, comp, comp.x * cw, comp.y * ch, comp.w * cw, comp.h * ch, dragging = false)
        }
        dragComp?.let { comp ->
            drawComp(canvas, comp, dragVisualX, dragVisualY, comp.w * cw, comp.h * ch, dragging = true)
            if (!isValid(comp.x, comp.y, comp.w, comp.h, comp)) {
                tmpRect.set(comp.x * cw, comp.y * ch, (comp.x + comp.w) * cw, (comp.y + comp.h) * ch)
                borderPaint.color = Color.rgb(210, 59, 59)
                canvas.drawRoundRect(tmpRect, dp(6), dp(6), borderPaint)
                borderPaint.color = Color.rgb(51, 64, 79)
            }
        }

        addDef?.let { def ->
            val wPx = def.w * cw
            val hPx = def.h * ch
            val left = addPointerX - wPx / 2f
            val top = addPointerY - hPx - dp(28)
            tmpRect.set(left, top, left + wPx, top + hPx)
            val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(46, 3, 161, 252)
            }
            canvas.drawRoundRect(tmpRect, dp(8), dp(8), ghostPaint)
            val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(2)
                color = Color.rgb(3, 161, 252)
                pathEffect = DashPathEffect(floatArrayOf(dp(8), dp(6)), 0f)
            }
            canvas.drawRoundRect(tmpRect, dp(8), dp(8), dash)
            textPaint.textSize = dp(13)
            textPaint.color = Color.rgb(7, 90, 138)
            drawCentered(canvas, def.label, left + wPx / 2f, top + hPx / 2f, textPaint, wPx - dp(8))
            textPaint.color = Color.rgb(26, 32, 39)
        }
    }

    private fun drawTopBar(canvas: Canvas) {
        val cw = cellW()
        val ch = cellH()
        fillPaint.color = Color.rgb(217, 228, 238)
        rect.set(0f, 0f, width.toFloat(), ch)
        canvas.drawRect(rect, fillPaint)

        // separator lines
        fillPaint.color = Color.rgb(168, 184, 200)
        for (i in 1 until COLS) {
            val lx = i * cw
            if (i == 1 || i == 9 || i == 15) canvas.drawLine(lx, 0f, lx, ch, fillPaint)
            if (settingsMode && (i == 12)) canvas.drawLine(lx, 0f, lx, ch, fillPaint)
        }

        // status lamp
        val lampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 165, 101) }
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 34, 165, 101) }
        val cx = cw / 2f
        val cy = ch / 2f
        val r = minOf(cw, ch) * 0.18f
        canvas.drawCircle(cx, cy, r * 2.1f, haloPaint)
        canvas.drawCircle(cx, cy, r, lampPaint)

        textPaint.color = Color.rgb(26, 32, 39)
        textPaint.typeface = Typeface.DEFAULT_BOLD

        // preset
        presetRect().let { r ->
            fillPaint.color = Color.WHITE
            canvas.drawRect(r, fillPaint)
            textPaint.textSize = dp(13)
            drawCentered(canvas, "プリセット: $activeLayout", r.centerX(), r.centerY(), textPaint, r.width() - dp(8))
        }

        if (settingsMode) {
            editRect().let { r ->
                fillPaint.color = Color.WHITE
                canvas.drawRect(r, fillPaint)
                textPaint.textSize = dp(12)
                drawCentered(canvas, "編集", r.centerX(), r.centerY(), textPaint, r.width() - dp(4))
            }
            addRect().let { r ->
                val isMoveDrag = dragComp != null
                fillPaint.color = when {
                    isMoveDrag && dragOverAdd -> Color.rgb(210, 59, 59)
                    isMoveDrag -> Color.rgb(247, 215, 215)
                    else -> Color.WHITE
                }
                canvas.drawRect(r, fillPaint)
                textPaint.color = when {
                    isMoveDrag && dragOverAdd -> Color.WHITE
                    isMoveDrag -> Color.rgb(138, 31, 31)
                    else -> Color.rgb(26, 32, 39)
                }
                textPaint.textSize = dp(12)
                drawCentered(canvas, if (isMoveDrag) "削除" else "追加", r.centerX(), r.centerY(), textPaint, r.width() - dp(4))
                textPaint.color = Color.rgb(26, 32, 39)
            }
        }

        settingsRect().let { r ->
            fillPaint.color = if (settingsMode) Color.rgb(3, 161, 252) else Color.WHITE
            canvas.drawRect(r, fillPaint)
            textPaint.color = if (settingsMode) Color.WHITE else Color.rgb(26, 32, 39)
            textPaint.textSize = dp(13)
            drawCentered(canvas, "設定", r.centerX(), r.centerY(), textPaint, r.width() - dp(8))
            textPaint.color = Color.rgb(26, 32, 39)
        }
    }

    private fun drawComp(canvas: Canvas, comp: Comp, leftPx: Float, topPx: Float, wPx: Float, hPx: Float, dragging: Boolean) {
        rect.set(leftPx, topPx, leftPx + wPx, topPx + hPx)
        when (comp.type) {
            CompType.KEY -> {
                fillPaint.color = if (comp === pressedComp) Color.rgb(201, 214, 227) else Color.WHITE
                canvas.drawRoundRect(rect, dp(4), dp(4), fillPaint)
                canvas.drawRoundRect(rect, dp(4), dp(4), borderPaint)
                textPaint.color = Color.rgb(26, 32, 39)
                val fit = minOf(wPx / max(1, comp.label.length) / 0.72f, hPx * 0.42f)
                textPaint.textSize = fit.coerceIn(dp(9), dp(24))
                drawCentered(canvas, comp.label, rect.centerX(), rect.centerY(), textPaint, wPx - dp(8))
                if (settingsMode && !dragging) drawBadge(canvas, leftPx, topPx)
            }
            CompType.TRACKPAD, CompType.TRACKPAD_SCROLL -> {
                val hasStrip = comp.type == CompType.TRACKPAD_SCROLL
                val stripW = if (hasStrip) wPx * 0.2f else 0f
                val mainW = wPx - stripW
                val clickH = hPx / 6f

                // move area
                tmpRect.set(leftPx, topPx, leftPx + mainW, topPx + hPx - clickH)
                fillPaint.color = Color.rgb(226, 232, 240)
                canvas.drawRect(tmpRect, fillPaint)
                textPaint.color = Color.rgb(142, 160, 179)
                textPaint.textSize = minOf(dp(22), hPx * 0.16f).coerceAtLeast(dp(9))
                drawCentered(canvas, "TRACKPAD", leftPx + mainW / 2f, topPx + (hPx - clickH) / 2f, textPaint, mainW - dp(10))
                textPaint.color = Color.rgb(26, 32, 39)

                // clicks
                val clickTop = topPx + hPx - clickH
                fillPaint.color = Color.WHITE
                tmpRect.set(leftPx, clickTop, leftPx + mainW / 2f, topPx + hPx)
                canvas.drawRect(tmpRect, fillPaint)
                tmpRect.set(leftPx + mainW / 2f, clickTop, leftPx + mainW, topPx + hPx)
                canvas.drawRect(tmpRect, fillPaint)
                smallPaint.textSize = dp(11)
                smallPaint.color = Color.rgb(26, 32, 39)
                drawCentered(canvas, "L", leftPx + mainW / 4f, clickTop + clickH / 2f, smallPaint, mainW / 2f - dp(6))
                drawCentered(canvas, "R", leftPx + mainW * 0.75f, clickTop + clickH / 2f, smallPaint, mainW / 2f - dp(6))

                if (hasStrip) {
                    tmpRect.set(leftPx + mainW, topPx, leftPx + wPx, topPx + hPx)
                    fillPaint.color = Color.rgb(211, 219, 230)
                    canvas.drawRect(tmpRect, fillPaint)
                    smallPaint.color = Color.rgb(107, 124, 141)
                    smallPaint.textSize = dp(10)
                    drawCentered(canvas, "SCROLL", leftPx + mainW + stripW / 2f, topPx + hPx / 2f, smallPaint, stripW * 1.6f)
                    smallPaint.color = Color.rgb(26, 32, 39)
                }
                canvas.drawRoundRect(rect, dp(4), dp(4), borderPaint)
            }
        }
    }

    private fun badgeRectFor(comp: Comp, leftPx: Float, topPx: Float): RectF {
        val size = dp(14)
        val inset = dp(2)
        return RectF(leftPx + inset, topPx + inset, leftPx + inset + size, topPx + inset + size)
    }

    private fun drawBadge(canvas: Canvas, leftPx: Float, topPx: Float) {
        val r = badgeRectFor(Comp(CompType.KEY, "", 0, 0, 0, 0), leftPx, topPx)
        val cx = r.centerX()
        val cy = r.centerY()
        fillPaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawCircle(cx, cy, r.width() / 2f, fillPaint)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(26, 32, 39) }
        val dotR = dpF(1.6f).coerceAtLeast(1f)
        val gap = dp(4)
        canvas.drawCircle(cx, cy - gap, dotR, dotPaint)
        canvas.drawCircle(cx, cy, dotR, dotPaint)
        canvas.drawCircle(cx, cy + gap, dotR, dotPaint)
        val oldStyle = borderPaint.style
        borderPaint.style = Paint.Style.STROKE
        tmpRect.set(r)
        canvas.drawCircle(cx, cy, r.width() / 2f, borderPaint)
        borderPaint.style = oldStyle
    }

    private fun drawPalette(canvas: Canvas) {
        if (!settingsMode || !paletteOpen) return
        val pr = paletteRect()
        val alpha = if (addDef != null) 115 else 255
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.alpha = alpha
            color = Color.WHITE
        }
        canvas.drawRect(pr, panel)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.alpha = alpha
            style = Paint.Style.STROKE
            strokeWidth = dp(2)
            color = Color.rgb(51, 64, 79)
        }
        canvas.drawRect(pr, border)

        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.LEFT
        smallPaint.typeface = Typeface.DEFAULT_BOLD
        smallPaint.textSize = dp(13)
        smallPaint.color = Color.rgb(26, 32, 39)
        canvas.drawText("部品LIST（ドラッグで配置）", pr.left + dp(10), pr.top + dp(24), smallPaint)
        smallPaint.textAlign = Paint.Align.CENTER
        smallPaint.alpha = 255

        val headerH = dp(36)
        val itemH = dp(46)
        val gap = dp(8)
        for ((index, def) in paletteDefs.withIndex()) {
            val itemTop = pr.top + headerH + index * (itemH + gap) - paletteScroll
            val itemBottom = itemTop + itemH
            if (itemBottom < pr.top || itemTop > pr.bottom) continue
            val itemRect = RectF(pr.left + dp(8), itemTop, pr.right - dp(8), itemBottom)
            val itemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.alpha = alpha
                color = Color.WHITE
            }
            canvas.drawRoundRect(itemRect, dp(8), dp(8), itemPaint)
            val itemBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.alpha = alpha
                style = Paint.Style.STROKE
                strokeWidth = dpF(1.5f)
                color = Color.rgb(51, 64, 79)
            }
            canvas.drawRoundRect(itemRect, dp(8), dp(8), itemBorder)
            smallPaint.alpha = alpha
            smallPaint.typeface = Typeface.DEFAULT_BOLD
            smallPaint.textSize = dp(13)
            smallPaint.color = Color.rgb(26, 32, 39)
            canvas.drawText(def.label, itemRect.centerX(), itemRect.top + dp(19), smallPaint)
            smallPaint.typeface = Typeface.DEFAULT
            smallPaint.textSize = dp(11)
            smallPaint.color = Color.rgb(90, 107, 122)
            canvas.drawText(def.sub, itemRect.centerX(), itemRect.top + dp(36), smallPaint)
            smallPaint.alpha = 255
            smallPaint.color = Color.rgb(26, 32, 39)
        }
        smallPaint.typeface = Typeface.DEFAULT
    }

    // ---------- touch handling ----------

    private fun hitComponent(px: Float, py: Float): Comp? {
        // dragged component is drawn last, so check it first when present
        dragComp?.let { comp ->
            val cw = cellW(); val ch = cellH()
            if (px >= dragVisualX && px < dragVisualX + comp.w * cw &&
                py >= dragVisualY && py < dragVisualY + comp.h * ch
            ) return comp
        }
        for (i in components.indices.reversed()) {
            val comp = components[i]
            val left = comp.x * cellW()
            val top = comp.y * cellH()
            if (px >= left && px < left + comp.w * cellW() && py >= top && py < top + comp.h * cellH()) {
                return comp
            }
        }
        return null
    }

    private fun paletteItemAt(px: Float, py: Float): PaletteDef? {
        if (!paletteOpen || !settingsMode) return null
        val pr = paletteRect()
        if (px < pr.left || px > pr.right || py < pr.top || py > pr.bottom) return null
        val headerH = dp(36)
        val itemH = dp(46)
        val gap = dp(8)
        val contentY = py - pr.top - headerH + paletteScroll
        if (contentY < 0) return null
        val index = floor(contentY / (itemH + gap)).toInt()
        val within = contentY - index * (itemH + gap)
        if (within > itemH) return null
        return paletteDefs.getOrNull(index)
    }

    private fun maxPaletteScroll(): Float {
        val pr = paletteRect()
        val headerH = dp(36)
        val itemH = dp(46)
        val gap = dp(8)
        val contentH = headerH + paletteDefs.size * (itemH + gap)
        return max(0f, contentH - (pr.bottom - pr.top))
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val px = ev.x
        val py = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return handleDown(ev, px, py)
            MotionEvent.ACTION_MOVE -> handleMove(ev, px, py)
            MotionEvent.ACTION_UP -> handleUp(ev, px, py, cancelled = false)
            MotionEvent.ACTION_CANCEL -> handleUp(ev, px, py, cancelled = true)
        }
        return true
    }

    private fun handleDown(ev: MotionEvent, px: Float, py: Float): Boolean {
        if (py < topBarHeight()) {
            when {
                presetRect().contains(px, py) -> cycleLayout()
                settingsRect().contains(px, py) -> toggleSettingsMode()
                settingsMode && editRect().contains(px, py) -> showPresetEditDialog()
                settingsMode && addRect().contains(px, py) -> {
                    paletteOpen = !paletteOpen
                    invalidate()
                }
            }
            return true
        }

        if (settingsMode && paletteOpen) {
            val def = paletteItemAt(px, py)
            if (def != null) {
                addDef = def
                addPointerX = px
                addPointerY = py
                invalidate()
                return true
            }
            val pr = paletteRect()
            if (px >= pr.left && px <= pr.right && py >= pr.top && py <= pr.bottom) {
                paletteScrollDrag = true
                paletteLastY = py
                return true
            }
        }

        val comp = hitComponent(px, py) ?: return true

        if (settingsMode) {
            if (comp.type == CompType.KEY) {
                val leftPx = comp.x * cellW()
                val topPx = comp.y * cellH()
                if (badgeRectFor(comp, leftPx, topPx).contains(px, py)) {
                    showAssignDialog(comp)
                    return true
                }
            }
            dragComp = comp
            dragOrigX = comp.x
            dragOrigY = comp.y
            dragCellDx = cellX(px) - comp.x
            dragCellDy = cellY(py) - comp.y
            dragGrabPxX = px - comp.x * cellW()
            dragGrabPxY = py - comp.y * cellH()
            dragVisualX = comp.x * cellW()
            dragVisualY = comp.y * cellH()
            dragOverAdd = false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
            return true
        }

        pressedComp = comp
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        invalidate()
        return true
    }

    private fun handleMove(ev: MotionEvent, px: Float, py: Float) {
        if (addDef != null) {
            addPointerX = px
            addPointerY = py
            invalidate()
            return
        }
        if (paletteScrollDrag) {
            val dy = py - paletteLastY
            paletteLastY = py
            paletteScroll = (paletteScroll - dy).coerceIn(0f, maxPaletteScroll())
            invalidate()
            return
        }
        val comp = dragComp ?: return
        dragOverAdd = addRect().contains(px, py)
        val nx = clampInt(cellX(px) - dragCellDx, 0, COLS - comp.w)
        val ny = clampInt(cellY(py) - dragCellDy, 1, ROWS - comp.h)
        comp.x = nx
        comp.y = ny
        dragVisualX = px - dragGrabPxX
        dragVisualY = py - dragGrabPxY
        invalidate()
    }

    private fun handleUp(ev: MotionEvent, px: Float, py: Float, cancelled: Boolean) {
        if (addDef != null) {
            val def = addDef!!
            val overAdd = addRect().contains(px, py)
            if (!cancelled && !overAdd) {
                val cw = cellW(); val ch = cellH()
                val targetX = clampInt(cellX(px) - def.w / 2, 0, COLS - def.w)
                val targetY = clampInt(cellY(py) - def.h / 2, 1, ROWS - def.h)
                val label = if (def.type == CompType.KEY) "キー" else "TRACKPAD"
                if (isValid(targetX, targetY, def.w, def.h, null)) {
                    components.add(Comp(def.type, label, targetX, targetY, def.w, def.h))
                } else {
                    findNearestValid(targetX, targetY, def.w, def.h, null)?.let { (nx, ny) ->
                        components.add(Comp(def.type, label, nx, ny, def.w, def.h))
                    }
                }
                saveState()
            }
            addDef = null
            invalidate()
            return
        }

        if (paletteScrollDrag) {
            paletteScrollDrag = false
            invalidate()
            return
        }

        val comp = dragComp
        if (comp != null) {
            val overAdd = addRect().contains(px, py) || dragOverAdd
            if (!cancelled && overAdd) {
                components.remove(comp)
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            } else if (cancelled) {
                comp.x = dragOrigX
                comp.y = dragOrigY
            } else if (!isValid(comp.x, comp.y, comp.w, comp.h, comp)) {
                val near = findNearestValid(comp.x, comp.y, comp.w, comp.h, comp)
                if (near != null) {
                    comp.x = near.first
                    comp.y = near.second
                } else {
                    comp.x = dragOrigX
                    comp.y = dragOrigY
                }
            }
            dragComp = null
            dragOverAdd = false
            saveState()
            invalidate()
            return
        }

        if (pressedComp != null) {
            pressedComp = null
            invalidate()
        }
    }

    private fun toggleSettingsMode() {
        settingsMode = !settingsMode
        if (!settingsMode) {
            paletteOpen = false
            dragComp = null
            addDef = null
        }
        invalidate()
    }

    private fun cycleLayout() {
        val keys = layouts.keys.toList()
        if (keys.isEmpty()) return
        val index = keys.indexOf(activeLayout).let { if (it < 0) 0 else it }
        activeLayout = keys[(index + 1) % keys.size]
        components = cloneComponents(layouts.getValue(activeLayout))
        saveState()
        invalidate()
    }

    // ---------- dialogs ----------

    private fun initialEntries(comp: Comp): List<Entry> {
        if (comp.entries.isNotEmpty()) return comp.entries.map { Entry(it.kind, it.value) }
        val current = comp.label
        if (Regex("^[A-Z0-9]{1,3}$").matches(current)) {
            return current.map { Entry("text", it.toString()) }
        }
        if (systemKeyOptions.contains(current)) return listOf(Entry("system", current))
        return emptyList()
    }

    private fun showAssignDialog(comp: Comp) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16).toInt(), dp(12).toInt(), dp(16).toInt(), dp(12).toInt())
        }
        val initial = initialEntries(comp)
        val typeSpinners = mutableListOf<Spinner>()
        val sysSpinners = mutableListOf<Spinner>()
        val textEdits = mutableListOf<EditText>()

        for (i in 0 until 3) {
            val title = TextView(context).apply {
                text = "キー${i + 1}"
                textSize = 12f
                setTextColor(Color.rgb(90, 107, 122))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10).toInt(), 0, dp(4).toInt())
            }
            root.addView(title)

            val typeSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, listOf("なし", "特殊キー", "アルファベット・数字")).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            }
            val sysSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, systemKeyOptions).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            }
            val textEdit = EditText(context).apply {
                hint = "A-Z / 0-9"
                filters = arrayOf(InputFilter.LengthFilter(1))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val filtered = s?.toString()?.uppercase()?.filter { it in 'A'..'Z' || it in '0'..'9' }?.take(1).orEmpty()
                        if (s?.toString() != filtered) {
                            setText(filtered)
                            setSelection(filtered.length)
                        }
                    }
                })
            }

            fun sync() {
                val type = typeSpinner.selectedItemPosition // 0 none, 1 system, 2 text
                sysSpinner.visibility = if (type == 1) View.VISIBLE else View.GONE
                textEdit.visibility = if (type == 2) View.VISIBLE else View.GONE
            }
            typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = sync()
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }

            val entry = initial.getOrNull(i)
            typeSpinner.setSelection(when (entry?.kind) {
                "system" -> 1
                "text" -> 2
                else -> 0
            })
            if (entry?.kind == "system") {
                val idx = systemKeyOptions.indexOf(entry.value)
                if (idx >= 0) sysSpinner.setSelection(idx)
            }
            if (entry?.kind == "text") textEdit.setText(entry.value)
            sync()

            root.addView(typeSpinner)
            root.addView(sysSpinner)
            root.addView(textEdit)
            typeSpinners.add(typeSpinner)
            sysSpinners.add(sysSpinner)
            textEdits.add(textEdit)
        }

        val hint = TextView(context).apply {
            text = "最大3つまで組み合わせて送ります。"
            textSize = 12f
            setTextColor(Color.rgb(90, 107, 122))
            setPadding(0, dp(10).toInt(), 0, 0)
        }
        root.addView(hint)

        val scroll = ScrollView(context).apply { addView(root) }
        AlertDialog.Builder(context)
            .setTitle("キー割り当て")
            .setView(scroll)
            .setPositiveButton("決定") { _, _ ->
                val entries = mutableListOf<Entry>()
                for (i in 0 until 3) {
                    when (typeSpinners[i].selectedItemPosition) {
                        1 -> entries.add(Entry("system", sysSpinners[i].selectedItem.toString()))
                        2 -> {
                            val v = textEdits[i].text.toString().uppercase()
                                .filter { it in 'A'..'Z' || it in '0'..'9' }.take(1)
                            if (v.isNotEmpty()) entries.add(Entry("text", v))
                        }
                    }
                }
                comp.entries.clear()
                comp.entries.addAll(entries.map { Entry(it.kind, it.value) })
                comp.label = if (entries.isEmpty()) "キー" else entries.joinToString("+") { it.value }
                saveState()
                invalidate()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun showPresetEditDialog() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16).toInt(), dp(12).toInt(), dp(16).toInt(), dp(12).toInt())
        }
        val nameEdit = EditText(context).apply { hint = "配置名（例: 片手用）" }
        root.addView(nameEdit)

        val listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun refreshList() {
            listContainer.removeAllViews()
            for (name in layouts.keys) {
                val b = Button(context).apply {
                    text = name
                    if (name == activeLayout) {
                        setBackgroundColor(Color.rgb(3, 161, 252))
                        setTextColor(Color.WHITE)
                    }
                    setOnClickListener {
                        activeLayout = name
                        components = cloneComponents(layouts.getValue(name))
                        saveState()
                        refreshList()
                        invalidate()
                    }
                }
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6).toInt() }
                listContainer.addView(b, params)
            }
        }

        val saveBtn = Button(context).apply {
            text = "現在の配置を保存"
            setOnClickListener {
                val name = nameEdit.text.toString().trim().ifEmpty { activeLayout }
                layouts[name] = cloneComponents(components)
                activeLayout = name
                saveState()
                refreshList()
                invalidate()
            }
        }
        val deleteBtn = Button(context).apply {
            text = "選択中を削除"
            setOnClickListener {
                if (layouts.size <= 1) {
                    Toast.makeText(context, "配置は最低1つ必要です", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                layouts.remove(activeLayout)
                activeLayout = layouts.keys.first()
                components = cloneComponents(layouts.getValue(activeLayout))
                saveState()
                refreshList()
                invalidate()
            }
        }
        root.addView(saveBtn)
        root.addView(deleteBtn)
        val listTitle = TextView(context).apply {
            text = "配置一覧"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14).toInt(), 0, dp(4).toInt())
        }
        root.addView(listTitle)
        root.addView(listContainer)
        refreshList()

        val scroll = ScrollView(context).apply { addView(root) }
        AlertDialog.Builder(context)
            .setTitle("プリセット編集")
            .setView(scroll)
            .setNegativeButton("閉じる", null)
            .show()
    }
}
