package com.kakuritu.wingrdpad.vol2

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Vol.2 generic pad prototype (native).
 *
 * Grid: 20 columns x 24 rows, origin at the top-left.
 * The top two rows are the system row; the remaining 22 x 20 area is the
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
        private const val ROWS = 24
        private const val PREFS = "vol2_prototype"
        private const val KEY_STATE = "state_v4"
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Int): Float = v * density
    private fun dpF(v: Float): Float = v * density

    private var settingsMode = false
    private var paletteOpen = false
    private var paletteScroll = 0f

    private var layouts: LinkedHashMap<String, MutableList<Comp>> = LinkedHashMap()
    private var activeLayout: String = ""
    private var components: MutableList<Comp> = mutableListOf()

    private var pressedComp: Comp? = null

    // ---- WingRDP communication (set from MainActivity) ----
    var onKeyEntries: ((List<Entry>) -> Unit)? = null
    var onMouseMove: ((Int, Int) -> Unit)? = null
    var onMouseTap: ((String) -> Unit)? = null
    var onMouseButton: ((String, Boolean) -> Unit)? = null
    var onMouseScroll: ((Int, Int) -> Unit)? = null

    /** SAF file export/import callbacks supplied by MainActivity. */
    var onJsonFileExportRequested: ((json: String, filename: String) -> Unit)? = null
    var onJsonFileImportRequested: (() -> Unit)? = null

    /** 0=connecting(gray), 1=connected(green), 2=retrying(red) */
    var connectionState: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    var trackpadSensitivity = 1.0f
    var scrollFactor = 1.5f
    var naturalScroll = false
    var scrollInertia = false

    private val handler = Handler(Looper.getMainLooper())

    private enum class TpGesture { NONE, MOVE, STRIP_SCROLL, TWO_SCROLL, CLICK }
    private var tpGesture = TpGesture.NONE
    private var tpComp: Comp? = null
    private var tpActiveId = -1
    private var tpMovePointerId = -1
    private var tpScrollA = -1
    private var tpScrollB = -1
    private var tpLastX = 0f
    private var tpLastY = 0f
    private var tpLastAX = 0f
    private var tpLastAY = 0f
    private var tpLastBX = 0f
    private var tpLastBY = 0f
    private var tpDownTime = 0L
    private var tpTotalDist = 0f
    private var tpLeftHeld = false
    private var tpClickSide = 0 // 1=left, 2=right
    private var tpRemX = 0f
    private var tpRemY = 0f
    private var tpScrollRemX = 0f
    private var tpScrollRemY = 0f
    private var tpScrollSent = false
    private var tpVelX = 0f
    private var tpVelY = 0f
    private var tpLastScrollTime = 0L
    private var flingVelX = 0f
    private var flingVelY = 0f
    private var flingRemX = 0f
    private var flingRemY = 0f
    private var lastFlingMs = 0L
    private var flinging = false

    private val tpLongPressRunnable = Runnable {
        if (tpGesture == TpGesture.MOVE && tpActiveId != -1 && tpTotalDist < 24f) {
            tpLeftHeld = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onMouseButton?.invoke("left", true)
        }
    }

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!flinging) return
            val now = SystemClock.uptimeMillis()
            val dtMs = (now - lastFlingMs).coerceIn(1L, 100L)
            lastFlingMs = now
            val dt = dtMs / 1000f
            val scaledX = flingVelX * dt + flingRemX
            val scaledY = flingVelY * dt + flingRemY
            val sx = scaledX.toInt()
            val sy = scaledY.toInt()
            flingRemX = scaledX - sx
            flingRemY = scaledY - sy
            if (sx != 0 || sy != 0) onMouseScroll?.invoke(sx, sy)
            val friction = exp(-4.0 * dt.toDouble()).toFloat()
            flingVelX *= friction
            flingVelY *= friction
            if (hypot(flingVelX.toDouble(), flingVelY.toDouble()) >= 80.0) {
                handler.postDelayed(this, 16L)
            } else {
                flinging = false
                flingVelX = 0f
                flingVelY = 0f
            }
        }
    }

    fun stopScrollFling() {
        handler.removeCallbacks(flingRunnable)
        flinging = false
        flingVelX = 0f
        flingVelY = 0f
        flingRemX = 0f
        flingRemY = 0f
    }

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
    private var paletteCandidate: PaletteDef? = null
    private var paletteDeciding = false
    private var paletteStartX = 0f
    private var paletteStartY = 0f
    private var paletteStartScroll = 0f

    private val paletteDefs: List<PaletteDef> = buildList {
        add(PaletteDef(CompType.TRACKPAD, context.getString(R.string.palette_trackpad), context.getString(R.string.palette_size, 12, 16), 16, 12))
        add(PaletteDef(CompType.TRACKPAD_SCROLL, context.getString(R.string.palette_trackpad_scroll), context.getString(R.string.palette_size, 12, 20), 20, 12))
        val baseSizes = listOf(
            1 to 1, 1 to 2, 1 to 4, 1 to 5, 1 to 10,
            2 to 1, 2 to 2, 2 to 4, 2 to 5, 2 to 10,
            3 to 1, 3 to 2, 3 to 4, 3 to 5, 3 to 10,
        )
        for ((h, w) in baseSizes) {
            add(PaletteDef(CompType.KEY, context.getString(R.string.palette_key), context.getString(R.string.palette_size, h * 2, w * 2), w * 2, h * 2))
        }
    }

    // Stable IDs for system keys; display labels come from string resources.
    private val systemKeyOptions = listOf(
        "enter", "space", "esc", "tab", "backspace", "delete",
        "f1", "f2", "f3", "f4", "f5", "f6", "f7", "f8", "f9", "f10", "f11", "f12",
        "arrow_up", "arrow_down", "arrow_left", "arrow_right", "page_up", "page_down", "home", "end",
        "ctrl", "shift", "alt", "left_click", "right_click", "wheel_up", "wheel_down",
    )

    private fun systemLabel(id: String): String = context.getString(
        when (id) {
            "enter" -> R.string.sys_enter
            "space" -> R.string.sys_space
            "esc" -> R.string.sys_esc
            "tab" -> R.string.sys_tab
            "backspace" -> R.string.sys_backspace
            "delete" -> R.string.sys_delete
            "f1" -> R.string.sys_f1
            "f2" -> R.string.sys_f2
            "f3" -> R.string.sys_f3
            "f4" -> R.string.sys_f4
            "f5" -> R.string.sys_f5
            "f6" -> R.string.sys_f6
            "f7" -> R.string.sys_f7
            "f8" -> R.string.sys_f8
            "f9" -> R.string.sys_f9
            "f10" -> R.string.sys_f10
            "f11" -> R.string.sys_f11
            "f12" -> R.string.sys_f12
            "arrow_up" -> R.string.sys_arrow_up
            "arrow_down" -> R.string.sys_arrow_down
            "arrow_left" -> R.string.sys_arrow_left
            "arrow_right" -> R.string.sys_arrow_right
            "page_up" -> R.string.sys_page_up
            "page_down" -> R.string.sys_page_down
            "home" -> R.string.sys_home
            "end" -> R.string.sys_end
            "ctrl" -> R.string.sys_ctrl
            "shift" -> R.string.sys_shift
            "alt" -> R.string.sys_alt
            "left_click" -> R.string.sys_left_click
            "right_click" -> R.string.sys_right_click
            "wheel_up" -> R.string.sys_wheel_up
            "wheel_down" -> R.string.sys_wheel_down
            else -> R.string.sys_enter
        }
    )

    private val legacySystemLabels = listOf(
        "Enter", "Space", "Esc", "Tab", "Backspace", "Delete",
        "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
        "↑", "↓", "←", "→", "PageUp", "PageDown", "Home", "End",
        "Ctrl", "Shift", "Alt", "左クリック", "右クリック", "ホイール上", "ホイール下",
    )

    private fun normalizeSystemValue(value: String): String {
        if (systemKeyOptions.contains(value)) return value
        val idx = legacySystemLabels.indexOf(value)
        return if (idx >= 0) systemKeyOptions[idx] else value
    }

    private fun refreshCompLabels(list: List<Comp>) {
        for (comp in list) {
            if (comp.entries.isEmpty()) continue
            comp.label = comp.entries.joinToString("+") { entry ->
                if (entry.kind == "text") entry.value else systemLabel(entry.value)
            }
        }
    }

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
        color = Color.rgb(138, 151, 165)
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
    private fun topBarHeight() = cellH() * 2f

    private fun presetRect() = RectF(cellW(), 0f, 9 * cellW(), topBarHeight())
    private fun editRect() = RectF(9 * cellW(), 0f, 12 * cellW(), topBarHeight())
    private fun addRect() = RectF(12 * cellW(), 0f, 15 * cellW(), topBarHeight())
    private fun settingsRect() = RectF(15 * cellW(), 0f, width.toFloat(), topBarHeight())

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
        if (x < 0 || y < 2 || x + w > COLS || y + h > ROWS) return false
        val probe = Comp(CompType.KEY, "", x, y, w, h)
        return components.all { it === ignore || !overlaps(probe, it) }
    }

    private fun findNearestValid(origX: Int, origY: Int, w: Int, h: Int, ignore: Comp?): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (yy in 2..(ROWS - h)) {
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
        Comp(CompType.KEY, "ESC", 0, 2, 4, 2),
        Comp(CompType.KEY, "A", 4, 2, 4, 4),
        Comp(CompType.KEY, "B", 8, 2, 4, 4),
        Comp(CompType.KEY, "C", 12, 2, 4, 4),
        Comp(CompType.KEY, "D", 16, 2, 4, 4),
        Comp(CompType.KEY, "Enter", 0, 6, 20, 2),
        Comp(CompType.KEY, "Space", 0, 8, 20, 2),
        Comp(CompType.TRACKPAD_SCROLL, "TRACKPAD", 0, 12, 20, 12),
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
                    val list = compsFromJson(arr)
                    // 空の配置もプリセットとして保持する
                    loaded[name] = list
                }
                if (loaded.isNotEmpty()) {
                    layouts = loaded
                    val savedActive = root.optString("active", "")
                    activeLayout = if (loaded.containsKey(savedActive)) savedActive else loaded.keys.first()
                    components = cloneComponents(layouts.getValue(activeLayout))
                    refreshCompLabels(components)
                    return
                }
            } catch (_: Exception) {
            }
        }
        val defaultName = context.getString(R.string.preset_default_label)
        layouts = linkedMapOf(defaultName to defaultComponents())
        activeLayout = defaultName
        components = cloneComponents(layouts.getValue(activeLayout))
    }

    private fun syncActiveLayout() {
        layouts[activeLayout] = cloneComponents(components)
    }

    private fun compToJson(c: Comp): JSONObject {
        val type = when (c.type) {
            CompType.KEY -> "key"
            CompType.TRACKPAD -> "trackpad"
            CompType.TRACKPAD_SCROLL -> "trackpad-scroll"
        }
        val entries = JSONArray()
        for (e in c.entries.take(3)) {
            entries.put(JSONObject().apply {
                put("kind", e.kind)
                put("value", e.value)
            })
        }
        return JSONObject().apply {
            put("type", type)
            put("label", c.label)
            put("x", c.x)
            put("y", c.y)
            put("w", c.w)
            put("h", c.h)
            put("entries", entries)
        }
    }

    private fun compsToJson(list: List<Comp>): JSONArray =
        JSONArray().apply { list.forEach { put(compToJson(it)) } }

    private fun layoutsToJson(map: Map<String, List<Comp>>): JSONObject =
        JSONObject().apply {
            for ((name, list) in map) put(name, compsToJson(list))
        }

    private fun compFromJson(o: JSONObject): Comp? {
        val w = o.optInt("w", 2)
        val h = o.optInt("h", 2)
        if (w <= 0 || h <= 0) return null
        val type = when (o.optString("type")) {
            "trackpad" -> CompType.TRACKPAD
            "trackpad-scroll" -> CompType.TRACKPAD_SCROLL
            else -> CompType.KEY
        }
        val comp = Comp(
            type,
            o.optString("label", context.getString(R.string.palette_key)),
            o.optInt("x"), o.optInt("y"), w, h,
        )
        val entries = o.optJSONArray("entries")
        if (entries != null) {
            for (j in 0 until min(entries.length(), 3)) {
                val e = entries.optJSONObject(j) ?: continue
                val kind = e.optString("kind")
                val rawValue = e.optString("value")
                val safeKind = if (kind == "text" || kind == "system") kind else continue
                val safeValue = if (kind == "system") normalizeSystemValue(rawValue) else rawValue
                comp.entries.add(Entry(safeKind, safeValue))
            }
        }
        return comp
    }

    private fun compsFromJson(arr: JSONArray): MutableList<Comp> =
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { compFromJson(it) }
        }.toMutableList()

    private fun persistStateOnly() {
        try {
            val root = JSONObject().apply {
                put("layouts", layoutsToJson(layouts))
                put("active", activeLayout)
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_STATE, root.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun saveState() {
        syncActiveLayout()
        persistStateOnly()
    }

    // ---------- JSON backup / sharing ----------

    /** 全プリセットと選択中プリセットを、そのまま復元できるJSONへ。 */
    fun exportBackupJson(): String {
        syncActiveLayout()
        persistStateOnly()
        return JSONObject().apply {
            put("app", "WingRDPad-FX")
            put("version", 1)
            put("activePreset", activeLayout)
            put("presets", layoutsToJson(layouts))
        }.toString(2)
    }

    /** 現在選択しているプリセットだけを、共有・転用しやすいJSONへ。 */
    fun exportSelectedJson(): String {
        syncActiveLayout()
        persistStateOnly()
        return JSONObject().apply {
            put("app", "WingRDPad-FX")
            put("version", 1)
            put("name", activeLayout)
            put("preset", compsToJson(components))
        }.toString(2)
    }

    private fun parseStrictComps(arr: JSONArray): List<Comp>? {
        val result = mutableListOf<Comp>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            result.add(compFromJson(obj) ?: return null)
        }
        return result
    }

    private fun componentBoundsValid(list: List<Comp>): Boolean {
        for (comp in list) {
            if (comp.x < 0 || comp.y < 2) return false
            if (comp.x + comp.w > COLS || comp.y + comp.h > ROWS) return false
        }
        for (i in list.indices) {
            for (j in i + 1 until list.size) {
                if (overlaps(list[i], list[j])) return false
            }
        }
        return true
    }

    /** JSONバックアップから全プリセットを復元する。壊れたJSONでは現在の設定を変更しない。 */
    fun importSettingsJson(json: String): Boolean {
        return try {
            val root = JSONObject(json)
            if (root.has("app") && root.optString("app") != "WingRDPad-FX") return false

            val presetsObj = root.optJSONObject("presets") ?: root.optJSONObject("layouts")
            if (presetsObj == null) return importSharedPreset(root)

            val loaded = LinkedHashMap<String, MutableList<Comp>>()
            val names = presetsObj.keys()
            while (names.hasNext()) {
                val rawName = names.next()
                val name = rawName.trim()
                if (name.isEmpty()) return false
                if (loaded.containsKey(name)) return false
                val arr = presetsObj.optJSONArray(rawName) ?: return false
                val list = parseStrictComps(arr) ?: return false
                if (!componentBoundsValid(list)) return false
                loaded[name] = list.toMutableList()
            }
            if (loaded.isEmpty()) return false

            val requestedActive = root.optString(
                "activePreset",
                root.optString("active", ""),
            )
            val newActive =
                if (loaded.containsKey(requestedActive)) requestedActive else loaded.keys.first()
            layouts.clear()
            layouts.putAll(loaded)
            activeLayout = newActive
            components = cloneComponents(layouts.getValue(newActive))
            refreshCompLabels(components)
            persistStateOnly()
            invalidate()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 共有用JSON（name + preset）を1つのプリセットとして追加／上書きする。 */
    private fun importSharedPreset(root: JSONObject): Boolean {
        val name = root.optString("name", "").trim().ifEmpty { activeLayout }.trim()
        if (name.isEmpty()) return false
        val arr = root.optJSONArray("preset") ?: return false
        val list = parseStrictComps(arr) ?: return false
        if (!componentBoundsValid(list)) return false

        syncActiveLayout()
        layouts[name] = list.toMutableList()
        activeLayout = name
        components = cloneComponents(list)
        refreshCompLabels(components)
        persistStateOnly()
        invalidate()
        return true
    }

    private fun safeFileName(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifEmpty { "wingrdpad-fx-layout" }
        return "$cleaned.json"
    }

    private fun copyJsonToClipboard(json: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("WingRDPad-FX JSON", json))
        Toast.makeText(context, R.string.json_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showJsonOutputDialog(json: String, title: String, filename: String) {
        val textView = TextView(context).apply {
            text = json
            textSize = 12f
            setTextColor(Color.rgb(26, 32, 39))
            setPadding(dp(12).toInt(), dp(10).toInt(), dp(12).toInt(), dp(10).toInt())
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(context).apply { addView(textView) }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(R.string.json_copy) { _, _ -> copyJsonToClipboard(json) }
            .setNeutralButton(R.string.json_save_file) { _, _ ->
                onJsonFileExportRequested?.invoke(json, filename)
            }
            .setNegativeButton(R.string.close, null)
            .show()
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

        for (comp in components) {
            if (comp === dragComp) continue
            drawComp(canvas, comp, comp.x * cw, comp.y * ch, comp.w * cw, comp.h * ch, dragging = false)
        }
        drawPalette(canvas)
        dragComp?.let { comp ->
            drawComp(canvas, comp, dragVisualX, dragVisualY, comp.w * cw, comp.h * ch, dragging = true)
            if (!isValid(comp.x, comp.y, comp.w, comp.h, comp)) {
                tmpRect.set(comp.x * cw, comp.y * ch, (comp.x + comp.w) * cw, (comp.y + comp.h) * ch)
                borderPaint.color = Color.rgb(210, 59, 59)
                canvas.drawRoundRect(tmpRect, dp(6), dp(6), borderPaint)
                borderPaint.color = Color.rgb(138, 151, 165)
            }
        }

        drawTopBar(canvas)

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
        val th = topBarHeight()
        fillPaint.color = Color.rgb(217, 228, 238)
        rect.set(0f, 0f, width.toFloat(), th)
        canvas.drawRect(rect, fillPaint)

        // separator lines are drawn after the buttons below

        // status lamp
        val lampColor = when (connectionState) {
            1 -> Color.rgb(34, 165, 101)
            2 -> Color.rgb(210, 59, 59)
            else -> Color.rgb(132, 148, 163)
        }
        val lampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lampColor }
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, Color.red(lampColor), Color.green(lampColor), Color.blue(lampColor))
        }
        val cx = cw / 2f
        val cy = th / 2f
        val r = minOf(cw, th) * 0.18f
        canvas.drawCircle(cx, cy, r * 2.1f, haloPaint)
        canvas.drawCircle(cx, cy, r, lampPaint)

        textPaint.color = Color.rgb(26, 32, 39)
        textPaint.typeface = Typeface.DEFAULT_BOLD

        // preset
        presetRect().let { r ->
            fillPaint.color = Color.WHITE
            canvas.drawRect(r, fillPaint)
            textPaint.textSize = dp(13)
            drawCentered(canvas, context.getString(R.string.top_preset, activeLayout), r.centerX(), r.centerY(), textPaint, r.width() - dp(8))
        }

        if (settingsMode) {
            editRect().let { r ->
                fillPaint.color = Color.WHITE
                canvas.drawRect(r, fillPaint)
                textPaint.textSize = dp(12)
                drawCentered(canvas, context.getString(R.string.top_edit), r.centerX(), r.centerY(), textPaint, r.width() - dp(4))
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
                drawCentered(canvas, context.getString(if (isMoveDrag) R.string.top_delete else R.string.top_add), r.centerX(), r.centerY(), textPaint, r.width() - dp(4))
                textPaint.color = Color.rgb(26, 32, 39)
            }
        }

        settingsRect().let { r ->
            fillPaint.color = if (settingsMode) Color.rgb(3, 161, 252) else Color.WHITE
            canvas.drawRect(r, fillPaint)
            textPaint.color = if (settingsMode) Color.WHITE else Color.rgb(26, 32, 39)
            textPaint.textSize = dp(13)
            drawCentered(canvas, context.getString(R.string.top_settings), r.centerX(), r.centerY(), textPaint, r.width() - dp(8))
            textPaint.color = Color.rgb(26, 32, 39)
        }

        // gray separators between the top-row buttons (drawn on top)
        val sepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(138, 151, 165)
            strokeWidth = dpF(1.5f)
        }
        val separators = if (settingsMode) listOf(1, 9, 12, 15) else listOf(1, 9, 15)
        for (i in separators) {
            val lx = i * cw
            canvas.drawLine(lx, 0f, lx, th, sepPaint)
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
                fillPaint.color = if (comp === tpComp && tpClickSide == 1) Color.rgb(201, 214, 227) else Color.WHITE
                tmpRect.set(leftPx, clickTop, leftPx + mainW / 2f, topPx + hPx)
                canvas.drawRect(tmpRect, fillPaint)
                fillPaint.color = if (comp === tpComp && tpClickSide == 2) Color.rgb(201, 214, 227) else Color.WHITE
                tmpRect.set(leftPx + mainW / 2f, clickTop, leftPx + mainW, topPx + hPx)
                canvas.drawRect(tmpRect, fillPaint)
                smallPaint.textSize = dp(11)
                smallPaint.color = Color.rgb(26, 32, 39)
                canvas.drawLine(leftPx + mainW / 2f, clickTop, leftPx + mainW / 2f, topPx + hPx, borderPaint)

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
        // ドラッグ中はLISTを隠して配置先を見通せるようにする
        if (addDef != null || dragComp != null) return
        val pr = paletteRect()
        val alpha = if (addDef != null || paletteDeciding) 115 else 255
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.alpha = alpha
            color = Color.WHITE
        }
        canvas.drawRect(pr, panel)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.alpha = alpha
            style = Paint.Style.STROKE
            strokeWidth = dp(2)
            color = Color.rgb(138, 151, 165)
        }
        canvas.drawRect(pr, border)

        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.LEFT
        smallPaint.typeface = Typeface.DEFAULT_BOLD
        smallPaint.textSize = dp(13)
        smallPaint.color = Color.rgb(26, 32, 39)
        canvas.drawText(context.getString(R.string.palette_title), pr.left + dp(10), pr.top + dp(24), smallPaint)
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
                color = Color.rgb(138, 151, 165)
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
            MotionEvent.ACTION_POINTER_DOWN -> if (!settingsMode) handleTrackpadPointerDown(ev)
            MotionEvent.ACTION_MOVE -> handleMove(ev, px, py)
            MotionEvent.ACTION_POINTER_UP -> if (!settingsMode) handleTrackpadPointerUp(ev)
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
            val pr = paletteRect()
            if (px >= pr.left && px <= pr.right && py >= pr.top && py <= pr.bottom) {
                paletteCandidate = paletteItemAt(px, py)
                paletteDeciding = true
                paletteStartX = px
                paletteStartY = py
                paletteStartScroll = paletteScroll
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

        if (comp.type == CompType.KEY) {
            stopScrollFling()
            pressedComp = comp
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            invalidate()
            return true
        }

        startTrackpadGesture(ev, comp, px, py)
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
        if (paletteDeciding) {
            val dx = px - paletteStartX
            val dy = py - paletteStartY
            val pr = paletteRect()
            val outToLeft = px < pr.left
            if (outToLeft || (abs(dx) > dp(24) && abs(dx) > abs(dy))) {
                val def = paletteCandidate
                if (def != null) {
                    paletteDeciding = false
                    paletteCandidate = null
                    addDef = def
                    addPointerX = px
                    addPointerY = py
                    invalidate()
                    return
                }
            }
            if (abs(dy) > dp(18) && abs(dy) > abs(dx) * 1.2f) {
                paletteDeciding = false
                paletteCandidate = null
                paletteScrollDrag = true
                paletteLastY = py
                paletteScroll = (paletteStartScroll - dy).coerceIn(0f, maxPaletteScroll())
                invalidate()
                return
            }
            return
        }
        if (!settingsMode && tpGesture != TpGesture.NONE) {
            trackpadMove(ev)
            return
        }
        val comp = dragComp ?: return
        dragOverAdd = addRect().contains(px, py)
        val nx = clampInt(cellX(px) - dragCellDx, 0, COLS - comp.w)
        val ny = clampInt(cellY(py) - dragCellDy, 2, ROWS - comp.h)
        comp.x = nx
        comp.y = ny
        dragVisualX = px - dragGrabPxX
        dragVisualY = py - dragGrabPxY
        invalidate()
    }

    private fun handleUp(ev: MotionEvent, px: Float, py: Float, cancelled: Boolean) {
        if (paletteDeciding) {
            paletteDeciding = false
            paletteCandidate = null
            invalidate()
            return
        }
        if (addDef != null) {
            val def = addDef!!
            val overAdd = addRect().contains(px, py)
            if (!cancelled && !overAdd) {
                val cw = cellW(); val ch = cellH()
                val targetX = clampInt(cellX(px) - def.w / 2, 0, COLS - def.w)
                val targetY = clampInt(cellY(py) - def.h / 2, 2, ROWS - def.h)
                val label = if (def.type == CompType.KEY) context.getString(R.string.palette_key) else "TRACKPAD"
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

        if (tpGesture != TpGesture.NONE) {
            finishTrackpad(ev, cancelled)
            pressedComp = null
            invalidate()
            return
        }

        if (pressedComp != null) {
            val pc = pressedComp!!
            pressedComp = null
            if (!cancelled && pc.type == CompType.KEY) {
                val entries = if (pc.entries.isNotEmpty()) {
                    pc.entries.map { Entry(it.kind, it.value) }
                } else {
                    initialEntries(pc)
                }
                onKeyEntries?.invoke(entries)
            }
            invalidate()
        }
    }

    // ---------- trackpad operation (operation screen) ----------

    private enum class TpZone { MOVE, STRIP, CLICK_L, CLICK_R }

    private fun tpZone(comp: Comp, px: Float, py: Float): TpZone {
        val left = comp.x * cellW()
        val top = comp.y * cellH()
        val wPx = comp.w * cellW()
        val hPx = comp.h * cellH()
        val stripW = if (comp.type == CompType.TRACKPAD_SCROLL) wPx * 0.2f else 0f
        val mainW = wPx - stripW
        val clickH = hPx / 6f
        return when {
            stripW > 0f && px >= left + mainW -> TpZone.STRIP
            py >= top + hPx - clickH -> if (px < left + mainW / 2f) TpZone.CLICK_L else TpZone.CLICK_R
            else -> TpZone.MOVE
        }
    }

    private fun resetTpVelocity(eventTime: Long = 0L) {
        tpVelX = 0f
        tpVelY = 0f
        tpLastScrollTime = eventTime
    }

    private fun recordTpVelocity(dx: Float, dy: Float, eventTime: Long) {
        val dtMs = if (tpLastScrollTime == 0L) 16L else (eventTime - tpLastScrollTime).coerceIn(1L, 100L)
        tpLastScrollTime = eventTime
        val dt = dtMs / 1000f
        tpVelX = tpVelX * 0.65f + (dx / dt) * 0.35f
        tpVelY = tpVelY * 0.65f + (dy / dt) * 0.35f
    }

    private fun startScrollFling(vx: Float, vy: Float) {
        if (!scrollInertia) return
        if (hypot(vx.toDouble(), vy.toDouble()) < 80.0) return
        handler.removeCallbacks(flingRunnable)
        flingVelX = vx
        flingVelY = vy
        flingRemX = 0f
        flingRemY = 0f
        lastFlingMs = SystemClock.uptimeMillis()
        flinging = true
        handler.post(flingRunnable)
    }

    private fun resetTpState() {
        tpGesture = TpGesture.NONE
        tpComp = null
        tpActiveId = -1
        tpMovePointerId = -1
        tpScrollA = -1
        tpScrollB = -1
        tpLeftHeld = false
        tpClickSide = 0
        tpTotalDist = 0f
        tpScrollSent = false
        tpRemX = 0f
        tpRemY = 0f
        tpScrollRemX = 0f
        tpScrollRemY = 0f
        resetTpVelocity()
    }

    private fun startTrackpadGesture(ev: MotionEvent, comp: Comp, px: Float, py: Float) {
        stopScrollFling()
        handler.removeCallbacks(tpLongPressRunnable)
        tpComp = comp
        tpActiveId = ev.getPointerId(ev.actionIndex)
        tpMovePointerId = -1
        tpScrollA = -1
        tpScrollB = -1
        tpLastX = px
        tpLastY = py
        tpDownTime = ev.eventTime
        tpTotalDist = 0f
        tpLeftHeld = false
        tpClickSide = 0
        tpRemX = 0f
        tpRemY = 0f
        tpScrollRemX = 0f
        tpScrollRemY = 0f
        tpScrollSent = false
        resetTpVelocity()
        when (tpZone(comp, px, py)) {
            TpZone.STRIP -> tpGesture = TpGesture.STRIP_SCROLL
            TpZone.CLICK_L -> {
                tpGesture = TpGesture.CLICK
                tpClickSide = 1
                onMouseButton?.invoke("left", true)
            }
            TpZone.CLICK_R -> {
                tpGesture = TpGesture.CLICK
                tpClickSide = 2
                onMouseButton?.invoke("right", true)
            }
            TpZone.MOVE -> {
                tpGesture = TpGesture.MOVE
                handler.postDelayed(tpLongPressRunnable, 420L)
            }
        }
        invalidate()
    }

    private fun emitTpMove(dx: Float, dy: Float) {
        val scaledX = dx * trackpadSensitivity + tpRemX
        val scaledY = dy * trackpadSensitivity + tpRemY
        val ix = scaledX.toInt()
        val iy = scaledY.toInt()
        tpRemX = scaledX - ix
        tpRemY = scaledY - iy
        if (ix != 0 || iy != 0) onMouseMove?.invoke(ix, iy)
    }

    private fun trackpadMove(ev: MotionEvent) {
        when (tpGesture) {
            TpGesture.MOVE -> {
                val idx = ev.findPointerIndex(tpActiveId)
                if (idx < 0) return
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                val dx = x - tpLastX
                val dy = y - tpLastY
                tpTotalDist += hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (tpTotalDist >= 24f && !tpLeftHeld) handler.removeCallbacks(tpLongPressRunnable)
                emitTpMove(dx, dy)
                tpLastX = x; tpLastY = y
            }
            TpGesture.STRIP_SCROLL -> {
                val idx = ev.findPointerIndex(tpActiveId)
                if (idx < 0) return
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                val dir = if (naturalScroll) -1f else 1f
                val rawDy = (y - tpLastY) * scrollFactor * dir
                val scaledY = rawDy + tpScrollRemY
                val iy = scaledY.toInt()
                tpScrollRemY = scaledY - iy
                recordTpVelocity(0f, rawDy, ev.eventTime)
                if (iy != 0) {
                    tpScrollSent = true
                    onMouseScroll?.invoke(0, iy)
                }
                tpLastX = x; tpLastY = y
            }
            TpGesture.TWO_SCROLL -> {
                val ia = ev.findPointerIndex(tpScrollA)
                val ib = ev.findPointerIndex(tpScrollB)
                if (ia < 0 || ib < 0) return
                val ax = ev.getX(ia); val ay = ev.getY(ia)
                val bx = ev.getX(ib); val by = ev.getY(ib)
                val midDx = (ax + bx - tpLastAX - tpLastBX) / 2f
                val midDy = (ay + by - tpLastAY - tpLastBY) / 2f
                tpTotalDist += hypot(midDx.toDouble(), midDy.toDouble()).toFloat()
                val dir = if (naturalScroll) -1f else 1f
                val rawDx = midDx * scrollFactor * dir
                val rawDy = midDy * scrollFactor * dir
                val scaledX = rawDx + tpScrollRemX
                val scaledY = rawDy + tpScrollRemY
                val ix = scaledX.toInt()
                val iy = scaledY.toInt()
                tpScrollRemX = scaledX - ix
                tpScrollRemY = scaledY - iy
                recordTpVelocity(rawDx, rawDy, ev.eventTime)
                if (ix != 0 || iy != 0) {
                    tpScrollSent = true
                    onMouseScroll?.invoke(ix, iy)
                }
                tpLastAX = ax; tpLastAY = ay; tpLastBX = bx; tpLastBY = by
            }
            TpGesture.CLICK -> {
                if (tpMovePointerId == -1) return
                val idx = ev.findPointerIndex(tpMovePointerId)
                if (idx < 0) return
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                emitTpMove(x - tpLastX, y - tpLastY)
                tpLastX = x; tpLastY = y
            }
            TpGesture.NONE -> Unit
        }
        invalidate()
    }

    private fun handleTrackpadPointerDown(ev: MotionEvent) {
        val newId = ev.getPointerId(ev.actionIndex)
        val x = ev.getX(ev.actionIndex)
        val y = ev.getY(ev.actionIndex)
        when (tpGesture) {
            TpGesture.MOVE, TpGesture.STRIP_SCROLL -> {
                handler.removeCallbacks(tpLongPressRunnable)
                if (tpLeftHeld) return
                val firstId = tpActiveId
                val firstIndex = ev.findPointerIndex(firstId)
                if (firstIndex < 0) return
                tpGesture = TpGesture.TWO_SCROLL
                tpScrollA = firstId
                tpScrollB = newId
                tpLastAX = ev.getX(firstIndex); tpLastAY = ev.getY(firstIndex)
                tpLastBX = x; tpLastBY = y
                tpScrollRemX = 0f; tpScrollRemY = 0f
                tpScrollSent = false
                tpTotalDist = 0f
                tpDownTime = ev.eventTime
                resetTpVelocity(ev.eventTime)
                tpActiveId = -1
            }
            TpGesture.CLICK -> {
                val comp = tpComp ?: return
                if (tpMovePointerId == -1 && tpZone(comp, x, y) == TpZone.MOVE) {
                    tpMovePointerId = newId
                    tpLastX = x; tpLastY = y
                }
            }
            else -> Unit
        }
    }

    private fun remainingPointerId(ev: MotionEvent, excludedId: Int): Int {
        for (i in 0 until ev.pointerCount) {
            val id = ev.getPointerId(i)
            if (id != excludedId) return id
        }
        return -1
    }

    private fun handleTrackpadPointerUp(ev: MotionEvent) {
        val liftedId = ev.getPointerId(ev.actionIndex)
        when (tpGesture) {
            TpGesture.TWO_SCROLL -> {
                if (ev.pointerCount == 2) {
                    if (!tpScrollSent && tpTotalDist < 24f && ev.eventTime - tpDownTime < 250L) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onMouseTap?.invoke("right")
                        tpScrollSent = true // suppress a following left tap
                    }
                    val remainingId = remainingPointerId(ev, liftedId)
                    tpScrollA = -1; tpScrollB = -1
                    if (remainingId == -1) {
                        tpGesture = TpGesture.NONE
                        return
                    }
                    val idx = ev.findPointerIndex(remainingId)
                    if (idx < 0) return
                    val x = ev.getX(idx); val y = ev.getY(idx)
                    tpActiveId = remainingId
                    tpLastX = x; tpLastY = y
                    tpDownTime = ev.eventTime
                    tpTotalDist = 0f
                    val comp = tpComp
                    if (comp != null) {
                        when (tpZone(comp, x, y)) {
                            TpZone.STRIP -> tpGesture = TpGesture.STRIP_SCROLL
                            TpZone.CLICK_L -> {
                                tpGesture = TpGesture.CLICK; tpClickSide = 1
                                onMouseButton?.invoke("left", true)
                            }
                            TpZone.CLICK_R -> {
                                tpGesture = TpGesture.CLICK; tpClickSide = 2
                                onMouseButton?.invoke("right", true)
                            }
                            TpZone.MOVE -> tpGesture = TpGesture.MOVE
                        }
                    } else {
                        tpGesture = TpGesture.MOVE
                    }
                    invalidate()
                    return
                }
                if (liftedId == tpScrollA || liftedId == tpScrollB) {
                    val other = if (liftedId == tpScrollA) tpScrollB else tpScrollA
                    var replacement = -1
                    for (i in 0 until ev.pointerCount) {
                        val id = ev.getPointerId(i)
                        if (id != liftedId && id != other) { replacement = id; break }
                    }
                    if (replacement == -1) {
                        tpGesture = TpGesture.NONE; tpScrollA = -1; tpScrollB = -1
                    } else if (liftedId == tpScrollA) {
                        tpScrollA = replacement
                    } else {
                        tpScrollB = replacement
                    }
                }
            }
            TpGesture.CLICK -> {
                if (liftedId == tpMovePointerId) tpMovePointerId = -1
                if (liftedId == tpActiveId) {
                    if (tpClickSide == 1) onMouseButton?.invoke("left", false)
                    if (tpClickSide == 2) onMouseButton?.invoke("right", false)
                    tpClickSide = 0
                    val remainingId = remainingPointerId(ev, liftedId)
                    if (remainingId == -1) {
                        tpGesture = TpGesture.NONE
                    } else {
                        val idx = ev.findPointerIndex(remainingId)
                        if (idx >= 0) {
                            tpActiveId = remainingId
                            tpLastX = ev.getX(idx); tpLastY = ev.getY(idx)
                            tpDownTime = ev.eventTime
                            tpTotalDist = 0f
                            tpGesture = TpGesture.MOVE
                        }
                    }
                    invalidate()
                }
            }
            else -> Unit
        }
    }

    private fun finishTrackpad(ev: MotionEvent, cancelled: Boolean) {
        handler.removeCallbacks(tpLongPressRunnable)
        val wasScroll = tpGesture == TpGesture.STRIP_SCROLL ||
            tpGesture == TpGesture.TWO_SCROLL || tpScrollSent
        val vx = tpVelX
        val vy = tpVelY
        val recent = tpLastScrollTime != 0L && ev.eventTime - tpLastScrollTime <= 150L
        when (tpGesture) {
            TpGesture.MOVE -> {
                if (tpLeftHeld) {
                    onMouseButton?.invoke("left", false)
                } else if (!cancelled && !tpScrollSent && tpTotalDist < 24f &&
                    ev.eventTime - tpDownTime < 250L
                ) {
                    onMouseTap?.invoke("left")
                }
            }
            TpGesture.CLICK -> {
                if (tpClickSide == 1) onMouseButton?.invoke("left", false)
                if (tpClickSide == 2) onMouseButton?.invoke("right", false)
            }
            else -> Unit
        }
        resetTpState()
        if (!cancelled && wasScroll && recent) startScrollFling(vx, vy)
    }

    private fun toggleSettingsMode() {
        settingsMode = !settingsMode
        if (!settingsMode) {
            paletteOpen = false
            dragComp = null
            addDef = null
            paletteDeciding = false
            paletteCandidate = null
            stopScrollFling()
            resetTpState()
        }
        invalidate()
    }

    private fun cycleLayout() {
        syncActiveLayout()
        val keys = layouts.keys.toList()
        if (keys.isEmpty()) return
        val index = keys.indexOf(activeLayout).let { if (it < 0) 0 else it }
        val next = keys[(index + 1) % keys.size]
        activeLayout = next
        components = cloneComponents(layouts.getValue(next))
        refreshCompLabels(components)
        persistStateOnly()
        invalidate()
    }

    // ---------- dialogs ----------

    private fun initialEntries(comp: Comp): List<Entry> {
        if (comp.entries.isNotEmpty()) {
            return comp.entries.map {
                Entry(it.kind, if (it.kind == "system") normalizeSystemValue(it.value) else it.value)
            }
        }
        val current = comp.label
        if (Regex("^[A-Z0-9]{1,3}$").matches(current)) {
            return current.map { Entry("text", it.toString()) }
        }
        val sid = normalizeSystemValue(current)
        if (systemKeyOptions.contains(sid)) return listOf(Entry("system", sid))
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
                text = context.getString(R.string.assign_slot, i + 1)
                textSize = 12f
                setTextColor(Color.rgb(90, 107, 122))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10).toInt(), 0, dp(4).toInt())
            }
            root.addView(title)

            val typeSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, listOf(context.getString(R.string.assign_none), context.getString(R.string.assign_system), context.getString(R.string.assign_text))).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            }
            val sysSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, systemKeyOptions.map { systemLabel(it) }).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            }
            val textEdit = EditText(context).apply {
                hint = context.getString(R.string.assign_text_hint)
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
            text = context.getString(R.string.assign_hint)
            textSize = 12f
            setTextColor(Color.rgb(90, 107, 122))
            setPadding(0, dp(10).toInt(), 0, 0)
        }
        root.addView(hint)

        val scroll = ScrollView(context).apply { addView(root) }
        AlertDialog.Builder(context)
            .setTitle(R.string.assign_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val entries = mutableListOf<Entry>()
                for (i in 0 until 3) {
                    when (typeSpinners[i].selectedItemPosition) {
                        1 -> entries.add(Entry("system", systemKeyOptions[sysSpinners[i].selectedItemPosition]))
                        2 -> {
                            val v = textEdits[i].text.toString().uppercase()
                                .filter { it in 'A'..'Z' || it in '0'..'9' }.take(1)
                            if (v.isNotEmpty()) entries.add(Entry("text", v))
                        }
                    }
                }
                comp.entries.clear()
                comp.entries.addAll(entries.map { Entry(it.kind, it.value) })
                comp.label = if (entries.isEmpty()) {
                    context.getString(R.string.palette_key)
                } else {
                    entries.joinToString("+") { if (it.kind == "text") it.value else systemLabel(it.value) }
                }
                saveState()
                invalidate()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPresetEditDialog() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16).toInt(), dp(12).toInt(), dp(16).toInt(), dp(12).toInt())
        }
        val nameEdit = EditText(context).apply { hint = context.getString(R.string.layout_name_hint) }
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
                        syncActiveLayout()
                        activeLayout = name
                        components = cloneComponents(layouts.getValue(name))
                        refreshCompLabels(components)
                        persistStateOnly()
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
            text = context.getString(R.string.save_layout)
            setOnClickListener {
                val name = nameEdit.text.toString().trim().ifEmpty { activeLayout }
                syncActiveLayout()
                if (name != activeLayout) {
                    layouts[name] = cloneComponents(components)
                    activeLayout = name
                } else {
                    layouts[name] = cloneComponents(components)
                }
                persistStateOnly()
                refreshList()
                invalidate()
            }
        }
        val deleteBtn = Button(context).apply {
            text = context.getString(R.string.delete_layout)
            setOnClickListener {
                if (layouts.size <= 1) {
                    Toast.makeText(context, R.string.layout_required, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                layouts.remove(activeLayout)
                activeLayout = layouts.keys.first()
                components = cloneComponents(layouts.getValue(activeLayout))
                refreshCompLabels(components)
                persistStateOnly()
                refreshList()
                invalidate()
            }
        }
        root.addView(saveBtn)
        root.addView(deleteBtn)

        val jsonTitle = TextView(context).apply {
            text = context.getString(R.string.json_section)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14).toInt(), 0, dp(4).toInt())
        }
        root.addView(jsonTitle)
        val jsonButtons = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val jsonButtonParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4).toInt() }
        jsonButtons.addView(Button(context).apply {
            text = context.getString(R.string.json_backup_export)
            setOnClickListener {
                onJsonFileExportRequested?.invoke(exportBackupJson(), "wingrdpad-fx-backup.json")
            }
        }, jsonButtonParams)
        jsonButtons.addView(Button(context).apply {
            text = context.getString(R.string.json_backup_import)
            setOnClickListener { onJsonFileImportRequested?.invoke() }
        }, jsonButtonParams)
        jsonButtons.addView(Button(context).apply {
            text = context.getString(R.string.json_share_import)
            setOnClickListener { onJsonFileImportRequested?.invoke() }
        }, jsonButtonParams)
        jsonButtons.addView(Button(context).apply {
            text = context.getString(R.string.json_share_export)
            setOnClickListener {
                showJsonOutputDialog(
                    exportSelectedJson(),
                    context.getString(R.string.json_share_title),
                    safeFileName(activeLayout),
                )
            }
        }, jsonButtonParams)
        root.addView(jsonButtons)

        val listTitle = TextView(context).apply {
            text = context.getString(R.string.layout_list)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14).toInt(), 0, dp(4).toInt())
        }
        root.addView(listTitle)
        root.addView(listContainer)
        refreshList()

        val scroll = ScrollView(context).apply { addView(root) }
        AlertDialog.Builder(context)
            .setTitle(R.string.preset_edit_title)
            .setView(scroll)
            .setNegativeButton(R.string.close, null)
            .show()
    }
}
