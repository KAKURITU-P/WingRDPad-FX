package com.kakuritu.wingrdpad.vol2

/**
 * WingRDP Display へ送る入力イベントの JSON シリアライザ。
 * プロトコル: 1 イベント 1 行の JSON、改行区切り。
 */
object EventJson {

    fun hello(appName: String = "wingrdpad-fx", displayTouchEnabled: Boolean = true): String =
        """{"t":"hello","app":"$appName","v":1,"displayTouch":$displayTouchEnabled}"""

    /** キーボードスキャンコードの押下・解放 */
    fun key(sc: Int, down: Boolean, ctrl: Boolean = false, shift: Boolean = false,
            alt: Boolean = false, win: Boolean = false, ext: Boolean = false): String {
        val c = if (ctrl) 1 else 0
        val s = if (shift) 1 else 0
        val a = if (alt) 1 else 0
        val w = if (win) 1 else 0
        val e = if (ext) 1 else 0
        return """{"t":"key","sc":$sc,"down":$down,"c":$c,"s":$s,"a":$a,"w":$w,"e":$e}"""
    }

    /** マウス相対移動 */
    fun mouse(dx: Int, dy: Int): String =
        """{"t":"mouse","dx":$dx,"dy":$dy}"""

    /** マウスクリック（単発） */
    fun tap(btn: String): String =
        """{"t":"tap","btn":"$btn"}"""

    /** マウスボタン押下・解放 */
    fun button(btn: String, down: Boolean): String =
        """{"t":"btn","btn":"$btn","down":$down}"""

    /** スクロール */
    fun scroll(dx: Int, dy: Int): String =
        """{"t":"scroll","dx":$dx,"dy":$dy}"""
}
