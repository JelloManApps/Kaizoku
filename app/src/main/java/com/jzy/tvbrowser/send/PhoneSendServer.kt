package com.jzy.tvbrowser.send

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ultra-lightweight on-demand LAN HTTP server for:
 *  - Sending a URL from a phone to Kaizoku via QR code
 *  - 1-click Download Backup (.json) and Upload Restore from any phone on the same Wi-Fi
 * Runs ONLY while the Phone QR dialog is open and shuts down completely on dismiss (0% idle overhead).
 */
class PhoneSendServer(
    private val onUrlReceived: (String) -> Unit,
    private val onBackupExportRequested: () -> String = { "{}" },
    private val onBackupImportReceived: (String) -> Pair<Boolean, String> = { false to "Backup restore unavailable" },
) {

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val running = AtomicBoolean(false)

    var listeningUrl: String = ""
        private set

    fun start(): String? {
        stop()
        val ip = findLocalIpv4Address() ?: return null
        val socket = try {
            ServerSocket(PREFERRED_PORT)
        } catch (_: Exception) {
            runCatching { ServerSocket(0) }.getOrNull()
        } ?: return null

        serverSocket = socket
        running.set(true)
        listeningUrl = "http://$ip:${socket.localPort}"

        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                Thread { handleClient(client) }.apply { isDaemon = true }.start()
            }
        }, "KaizokuPhoneSendServer").apply {
            isDaemon = true
            start()
        }

        Log.i(TAG, "PhoneSendServer listening at $listeningUrl")
        return listeningUrl
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        listeningUrl = ""
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore("?")

            var contentLength = 0
            while (true) {
                val header = reader.readLine() ?: break
                if (header.isEmpty()) break
                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = header.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            when {
                method == "GET" && path == "/backup.json" -> {
                    val backupJson = runCatching { onBackupExportRequested() }.getOrDefault("{}")
                    writeResponse(
                        sock = sock,
                        status = 200,
                        contentType = "application/json; charset=utf-8",
                        body = backupJson,
                        extraHeaders = "Content-Disposition: attachment; filename=\"kaizoku-backup.json\"\r\n",
                    )
                }
                method == "POST" && path == "/restore" -> {
                    val body = readBody(reader, contentLength, MAX_BACKUP_BYTES)
                    val (ok, msg) = runCatching { onBackupImportReceived(body) }
                        .getOrElse { false to (it.message ?: "Restore error") }
                    val respJson = JSONObject().apply {
                        put("ok", ok)
                        put("message", msg)
                    }.toString()
                    writeResponse(
                        sock = sock,
                        status = if (ok) 200 else 400,
                        contentType = "application/json; charset=utf-8",
                        body = respJson,
                    )
                }
                method == "POST" && path == "/send" -> {
                    val body = readBody(reader, contentLength, 4096)
                    val urlParam = parseFormUrlParam(body)
                    if (urlParam.isNotBlank()) {
                        onUrlReceived(urlParam)
                        writeResponse(sock, 200, "text/html; charset=utf-8", SUCCESS_HTML)
                    } else {
                        writeResponse(sock, 400, "text/html; charset=utf-8", PAGE_HTML)
                    }
                }
                else -> {
                    writeResponse(sock, 200, "text/html; charset=utf-8", PAGE_HTML)
                }
            }
        }
    }

    private fun readBody(reader: BufferedReader, contentLength: Int, maxBytes: Int): String {
        val len = contentLength.coerceIn(0, maxBytes)
        if (len == 0) return ""
        val buf = CharArray(len)
        var readTotal = 0
        while (readTotal < len) {
            val n = reader.read(buf, readTotal, len - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        return String(buf, 0, readTotal)
    }

    private fun parseFormUrlParam(body: String): String {
        for (pair in body.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == "url") {
                return runCatching {
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8").trim()
                }.getOrDefault("")
            }
        }
        return body.trim()
    }

    private fun writeResponse(
        sock: Socket,
        status: Int,
        contentType: String,
        body: String,
        extraHeaders: String = "",
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val statusText = if (status == 200) "OK" else "Bad Request"
        val header = buildString {
            append("HTTP/1.1 $status $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            if (extraHeaders.isNotEmpty()) append(extraHeaders)
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            val out = sock.getOutputStream()
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            out.write(bytes)
            out.flush()
        }
    }

    companion object {
        private const val TAG = "PhoneSendServer"
        private const val PREFERRED_PORT = 8765
        private const val MAX_BACKUP_BYTES = 512 * 1024

        fun findLocalIpv4Address(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                var fallback: String? = null
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("192.168.") || ip.startsWith("10.")) return ip
                            if (fallback == null) fallback = ip
                        }
                    }
                }
                fallback
            }.getOrNull()
        }

        private const val PAGE_HTML = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Kaizoku TV Companion</title>
<style>
body{margin:0;background:#050508;color:#F4F6FF;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:20px;box-sizing:border-box}
.card{width:100%;max-width:440px;background:#0D101B;border:1px solid #232B45;border-top:2px solid #00E5FF;border-radius:14px;padding:24px}
h1{margin:0 0 6px;font-weight:300;letter-spacing:.22em;font-size:20px}
h2{margin:22px 0 6px;padding-top:18px;border-top:1px solid #1C2338;font-weight:500;letter-spacing:.16em;font-size:12px;color:#00E5FF}
p{margin:0 0 14px;color:#8E96B8;font-size:13px;line-height:1.45}
input[type=text]{width:100%;box-sizing:border-box;padding:13px 14px;border-radius:10px;border:1px solid #232B45;background:#080A12;color:#F4F6FF;font-size:15px;outline:none}
input[type=text]:focus{border-color:#00E5FF}
button,.btn{display:block;width:100%;box-sizing:border-box;margin-top:12px;padding:12px;border:0;border-radius:10px;text-align:center;text-decoration:none;cursor:pointer;font-weight:700;font-size:14px;letter-spacing:.08em}
.primary{background:linear-gradient(90deg,#00D4FF,#A855F7,#FF2EE6);color:#fff}
.secondary{background:#121728;border:1px solid #273152;color:#00E5FF}
.secondary-m{background:#121728;border:1px solid #3B2452;color:#FF2EE6}
#status{margin-top:10px;font-size:12.5px;min-height:18px;color:#00F5C4}
</style></head><body>
<div class="card">
<h1>海賊 KAIZOKU</h1>
<p>Paste any streaming URL or search query to open on your TV.</p>
<form method="POST" action="/send">
<input name="url" type="text" placeholder="https://..." autofocus required>
<button class="primary" type="submit">OPEN ON TV</button>
</form>

<h2>BACKUP &amp; RESTORE</h2>
<p>Save or restore your renamed Bookmarks, cursor speeds, per-site prefs, and recent history.</p>
<a class="btn secondary" href="/backup.json" download="kaizoku-backup.json">⬇ DOWNLOAD BACKUP (.JSON)</a>
<input id="restoreFile" type="file" accept=".json,application/json" style="display:none">
<button type="button" class="btn secondary-m" onclick="document.getElementById('restoreFile').click()">⬆ RESTORE FROM BACKUP FILE</button>
<div id="status"></div>
</div>
<script>
document.getElementById('restoreFile').addEventListener('change', async (ev) => {
  const f = ev.target.files && ev.target.files[0];
  if (!f) return;
  const st = document.getElementById('status');
  st.style.color = '#00E5FF';
  st.textContent = 'Uploading backup to TV…';
  try {
    const text = await f.text();
    const res = await fetch('/restore', { method: 'POST', headers: {'Content-Type': 'application/json'}, body: text });
    const data = await res.json();
    st.style.color = data.ok ? '#00F5C4' : '#FF5C7A';
    st.textContent = (data.ok ? '✓ ' : '✕ ') + (data.message || 'Done');
  } catch (e) {
    st.style.color = '#FF5C7A';
    st.textContent = '✕ Upload failed — keep the QR window open on TV';
  }
  ev.target.value = '';
});
</script></body></html>"""

        private const val SUCCESS_HTML = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sent to Kaizoku</title>
<style>
body{margin:0;background:#050508;color:#F4F6FF;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;text-align:center;padding:20px}
.box{background:#0D101B;border:1px solid #00F5C4;border-radius:14px;padding:26px;max-width:360px}
h2{margin:0 0 8px;color:#00F5C4;font-weight:500}
a{color:#00E5FF;text-decoration:none;display:inline-block;margin-top:14px}
</style></head><body>
<div class="box"><h2>✓ Opened on Kaizoku TV</h2><p style="color:#8E96B8">Your link is now loading on the television.</p><a href="/">Back to Kaizoku Companion →</a></div>
</body></html>"""
    }
}
