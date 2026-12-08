package com.kakuritu.wingrdpad.vol2

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * WingRDP Display へのTCP接続クライアント。
 * 127.0.0.1:3390 に接続し、JSONイベントを送信する。
 * Display から送られてくる config などの行は [onConfig] で受け取る。
 * 自動再接続対応。
 */
class PadClient(
    private val context: Context,
    private val onStateChange: (ConnectionState) -> Unit = {},
    private val onConfig: (String) -> Unit = {},
) {

    enum class ConnectionState { CONNECTING, CONNECTED, RETRYING }

    @Volatile private var stopped = false
    @Volatile private var currentSocket: Socket? = null
    @Volatile private var connected = false

    companion object {
        private const val TAG = "WingRDPad-FX/PadClient"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val outgoing = LinkedBlockingQueue<String>()

    fun start() {
        stopped = false
        thread(name = "wingrdp-client") { connectLoop() }
    }

    fun stop() {
        stopped = true
        connected = false
        outgoing.offer("") // wake the writer loop
        try { currentSocket?.close() } catch (_: Exception) {}
        currentSocket = null
    }

    /** UIスレッドから非同期でイベントを送信（切断中はドロップ） */
    fun send(line: String) {
        if (!connected || stopped) return
        outgoing.offer(line)
    }

    private fun connectLoop() {
        while (!stopped) {
            try {
                val socket = Socket()
                currentSocket = socket
                Log.d(TAG, "Connecting to 127.0.0.1:3390...")
                socket.connect(InetSocketAddress("127.0.0.1", 3390), 5000)

                val reader = BufferedReader(
                    InputStreamReader(socket.getInputStream(), Charsets.UTF_8)
                )
                thread(name = "wingrdp-client-reader") {
                    try {
                        while (!stopped) {
                            val line = reader.readLine() ?: break
                            if (line.isNotBlank()) {
                                val json = line.trim()
                                mainHandler.post { onConfig(json) }
                            }
                        }
                    } catch (e: Exception) {
                        if (!stopped) Log.d(TAG, "Reader closed: ${e.message}")
                    }
                }

                BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)).use { writer ->
                    writeLine(writer, EventJson.hello())
                    Log.d(TAG, "Connected! Sent hello.")
                    connected = true
                    mainHandler.post { onStateChange(ConnectionState.CONNECTED) }

                    while (!stopped && !socket.isClosed) {
                        val event = outgoing.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        if (event.isEmpty()) break
                        writeLine(writer, event)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Connection lost: ${e.message}")
                connected = false
                if (!stopped) mainHandler.post { onStateChange(ConnectionState.RETRYING) }
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            } finally {
                try { currentSocket?.close() } catch (_: Exception) {}
                currentSocket = null
            }
        }
    }

    private fun writeLine(writer: BufferedWriter, line: String) {
        writer.write(line)
        writer.newLine()
        writer.flush()
    }
}
