package com.kakuritu.wingrdpad.vol2

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.Toast
import org.json.JSONObject

/**
 * Vol.2 generic pad prototype (native implementation).
 * Connects to WingRDP Display over TCP (127.0.0.1:3390) and sends
 * key assignments / trackpad input as newline-delimited JSON.
 */
class MainActivity : Activity() {

    private lateinit var padView: GridPadView
    private lateinit var padClient: PadClient
    private var pendingExportJson: String? = null

    companion object {
        private const val TAG = "WingRDPad-FX/MainActivity"
        private const val REQUEST_IMPORT_JSON = 1001
        private const val REQUEST_EXPORT_JSON = 1002

        private data class SystemKey(val sc: Int, val ext: Boolean = false, val mouse: String? = null)

        private val systemKeys: Map<String, SystemKey> = mapOf(
            "enter" to SystemKey(0x1C),
            "space" to SystemKey(0x39),
            "esc" to SystemKey(0x01),
            "tab" to SystemKey(0x0F),
            "backspace" to SystemKey(0x0E),
            "delete" to SystemKey(0x53, ext = true),
            "f1" to SystemKey(0x3B),
            "f2" to SystemKey(0x3C),
            "f3" to SystemKey(0x3D),
            "f4" to SystemKey(0x41),
            "f5" to SystemKey(0x3F),
            "f6" to SystemKey(0x40),
            "f7" to SystemKey(0x41),
            "f8" to SystemKey(0x42),
            "f9" to SystemKey(0x43),
            "f10" to SystemKey(0x44),
            "f11" to SystemKey(0x57),
            "f12" to SystemKey(0x58),
            "arrow_up" to SystemKey(0x48, ext = true),
            "arrow_down" to SystemKey(0x50, ext = true),
            "arrow_left" to SystemKey(0x4B, ext = true),
            "arrow_right" to SystemKey(0x4D, ext = true),
            "page_up" to SystemKey(0x49, ext = true),
            "page_down" to SystemKey(0x51, ext = true),
            "home" to SystemKey(0x47, ext = true),
            "end" to SystemKey(0x4F, ext = true),
            "ctrl" to SystemKey(0x1D),
            "shift" to SystemKey(0x2A),
            "alt" to SystemKey(0x38),
            "left_click" to SystemKey(0, mouse = "left"),
            "right_click" to SystemKey(0, mouse = "right"),
            "wheel_up" to SystemKey(0, mouse = "wheel_up"),
            "wheel_down" to SystemKey(0, mouse = "wheel_down"),
        )

        private val textScanCodes: Map<Char, Int> = mapOf(
            'A' to 0x1E, 'B' to 0x30, 'C' to 0x2E, 'D' to 0x20, 'E' to 0x12,
            'F' to 0x21, 'G' to 0x22, 'H' to 0x23, 'I' to 0x17, 'J' to 0x24,
            'K' to 0x25, 'L' to 0x26, 'M' to 0x32, 'N' to 0x31, 'O' to 0x18,
            'P' to 0x19, 'Q' to 0x10, 'R' to 0x13, 'S' to 0x1F, 'T' to 0x14,
            'U' to 0x16, 'V' to 0x2F, 'W' to 0x11, 'X' to 0x2D, 'Y' to 0x15,
            'Z' to 0x2C,
            '1' to 0x02, '2' to 0x03, '3' to 0x04, '4' to 0x05, '5' to 0x06,
            '6' to 0x07, '7' to 0x08, '8' to 0x09, '9' to 0x0A, '0' to 0x0B,
        )

        private val MODIFIER_CODES = setOf(0x1D, 0x2A, 0x38)
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        padView = GridPadView(this)
        setContentView(padView)

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE

        padView.onKeyEntries = { entries -> sendEntries(entries) }
        padView.onMouseMove = { dx, dy -> padClient.send(EventJson.mouse(dx, dy)) }
        padView.onMouseTap = { btn -> padClient.send(EventJson.tap(btn)) }
        padView.onMouseButton = { btn, down -> padClient.send(EventJson.button(btn, down)) }
        padView.onMouseScroll = { dx, dy -> padClient.send(EventJson.scroll(dx, dy)) }
        padView.onJsonFileExportRequested = { json, filename -> pickExportFile(json, filename) }
        padView.onJsonFileImportRequested = { pickImportFile() }

        padClient = PadClient(
            this,
            onStateChange = { state ->
                Log.d(TAG, "Connection state changed: $state")
                padView.connectionState = when (state) {
                    PadClient.ConnectionState.CONNECTED -> 1
                    PadClient.ConnectionState.RETRYING -> 2
                    else -> 0
                }
            },
            onConfig = { json -> applyConfig(json) },
        )
        padClient.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::padClient.isInitialized) padClient.stop()
    }

    /** SAF を使うため、JSON書き出し先をユーザーに選ばせる。 */
    private fun pickExportFile(json: String, filename: String) {
        pendingExportJson = json
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, filename)
        }.also { intent ->
            startActivityForResult(intent, REQUEST_EXPORT_JSON)
        }
    }

    private fun pickImportFile() {
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/json", "text/plain", "application/octet-stream"),
            )
        }.also { intent ->
            startActivityForResult(intent, REQUEST_IMPORT_JSON)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_IMPORT_JSON -> {
                if (resultCode != Activity.RESULT_OK) return
                val uri: Uri = data?.data ?: return
                try {
                    val json = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().decodeToString()
                    } ?: throw IllegalStateException("Could not read file")
                    if (padView.importSettingsJson(json)) {
                        Toast.makeText(this, R.string.json_import_done, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, R.string.json_invalid, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to import JSON", e)
                    Toast.makeText(this, R.string.json_read_failed, Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_EXPORT_JSON -> {
                val json = pendingExportJson
                pendingExportJson = null
                if (resultCode != Activity.RESULT_OK || json == null) return
                val uri: Uri = data?.data ?: return
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Could not open output file")
                    Toast.makeText(this, R.string.json_save_done, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to export JSON", e)
                    Toast.makeText(this, R.string.json_write_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun applyConfig(json: String) {
        try {
            val event = JSONObject(json)
            if (event.optString("t") != "config") return
            val language = LocaleHelper.normalize(
                event.optString("uiLanguage", LocaleHelper.FOLLOW_SYSTEM)
            )
            val languageChanged = language != LocaleHelper.uiLanguage(this)
            LocaleHelper.setUiLanguage(this, language)
            val cursorSpeed = event.optDouble("cursorSpeed", 1.0).toFloat()
            val scrollSpeed = event.optDouble("scrollSpeed", 1.0).toFloat()
            val naturalScroll = event.optBoolean("naturalScroll", false)
            val scrollInertia = event.optBoolean("scrollInertia", false)
            runOnUiThread {
                padView.trackpadSensitivity = cursorSpeed.coerceIn(0.5f, 3.0f)
                padView.scrollFactor = 1.5f * scrollSpeed.coerceIn(0.5f, 3.0f)
                padView.naturalScroll = naturalScroll
                padView.scrollInertia = scrollInertia
                if (!scrollInertia) padView.stopScrollFling()
                if (languageChanged) recreate()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse config: ${e.message}")
        }
    }

    /**
     * Sends up to three assignments like WingRDPad VN:
     * modifier down -> ordinary key down/up (or mouse action) -> modifier up.
     */
    private fun sendEntries(entries: List<GridPadView.Entry>) {
        data class Resolved(val sc: Int, val ext: Boolean, val mouse: String?)

        val resolved = mutableListOf<Resolved>()
        for (entry in entries) {
            when (entry.kind) {
                "text" -> {
                    val ch = entry.value.firstOrNull()?.uppercaseChar() ?: continue
                    val sc = textScanCodes[ch] ?: continue
                    resolved.add(Resolved(sc, false, null))
                }
                "system" -> {
                    val key = systemKeys[entry.value] ?: continue
                    resolved.add(Resolved(key.sc, key.ext, key.mouse))
                }
            }
        }
        if (resolved.isEmpty()) return

        val modifiers = resolved.filter { it.mouse == null && it.sc in MODIFIER_CODES }
        val ordinary = resolved.filterNot { it.mouse == null && it.sc in MODIFIER_CODES }

        for (modifier in modifiers) {
            padClient.send(EventJson.key(sc = modifier.sc, down = true, ext = modifier.ext))
        }
        for (item in ordinary) {
            when (item.mouse) {
                "left", "right" -> padClient.send(EventJson.tap(item.mouse))
                "wheel_up" -> padClient.send(EventJson.scroll(0, 120))
                "wheel_down" -> padClient.send(EventJson.scroll(0, -120))
                else -> {
                    padClient.send(EventJson.key(sc = item.sc, down = true, ext = item.ext))
                    padClient.send(EventJson.key(sc = item.sc, down = false, ext = item.ext))
                }
            }
        }
        for (modifier in modifiers.asReversed()) {
            padClient.send(EventJson.key(sc = modifier.sc, down = false, ext = modifier.ext))
        }
    }
}
