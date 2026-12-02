package app.quandian.data.lan

import app.quandian.data.imports.MAX_FILE_BYTES
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class LanUploadStatus { ADDED, DUPLICATE, FAILED }

data class LanUploadResult(val status: LanUploadStatus, val message: String)

/** One user-opened transfer session. [onUpload] owns the received file only during its call. */
class LanUploadServer private constructor(
    private val listener: ServerSocket,
    private val staging: File,
    private val page: ByteArray,
    private val onUpload: (String, File, String?) -> LanUploadResult,
) : Closeable {
    private val authority = "${listener.inetAddress.hostAddress}:${listener.localPort}"
    val url = "http://$authority/"
    val pairCode = SecureRandom().nextInt(1_000_000).toString().padStart(6, '0')

    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val closed = AtomicBoolean(false)
    private val uploading = AtomicBoolean(false)
    private val workers = ThreadPoolExecutor(
        0, 5, 15, TimeUnit.SECONDS, SynchronousQueue<Runnable>(),
        { task -> Thread(task, "quandian-lan-client").apply { isDaemon = true } },
    )
    private var failedCodes = 0
    private var attemptsResetAt = 0L

    private fun acceptConnections() {
        try {
            while (!closed.get()) {
                val socket = listener.accept()
                sockets.add(socket)
                try {
                    if (closed.get()) throw RejectedExecutionException()
                    workers.execute {
                        try {
                            socket.use { handle(it) }
                        } finally {
                            sockets.remove(socket)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    sockets.remove(socket)
                    socket.close()
                }
            }
        } catch (_: IOException) {
            close()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { listener.close() }
        workers.shutdown()
        sockets.forEach { runCatching { it.close() } }
    }

    private fun handle(socket: Socket) {
        // Closing the session, a disconnected browser, and an incomplete request can all close the socket.
        try {
            socket.soTimeout = 10_000
            val input = socket.getInputStream().buffered()
            val output = socket.getOutputStream()
            try {
                val request = readRequest(input)
                val headers = request.headers
                if (headers["host"] != authority) throw HttpError(403, "请使用手机上显示的网址。")
                if (headers["origin"]?.let { it != "http://$authority" } == true) {
                    throw HttpError(403, "请从圈点的局域网导入页面发送。")
                }
                when {
                    request.path == "/" && request.method == "GET" ->
                        respond(output, 200, "text/html; charset=utf-8", page)
                    request.path == "/upload" && request.method == "POST" ->
                        receive(socket, input, output, headers)
                    request.path == "/" || request.path == "/upload" ->
                        throw HttpError(405, "此地址不支持这种请求。")
                    else -> throw HttpError(404, "这个页面不存在。")
                }
            } catch (e: HttpError) {
                result(output, e.code, LanUploadResult(LanUploadStatus.FAILED, e.message.orEmpty()))
            } catch (_: SocketTimeoutException) {
                result(output, 408, LanUploadResult(LanUploadStatus.FAILED, "传输超时，请重新发送。"))
            } catch (_: EOFException) {
                result(output, 400, LanUploadResult(LanUploadStatus.FAILED, "接收中断，请重新发送完整文件。"))
            } catch (_: Exception) {
                result(output, 500, LanUploadResult(LanUploadStatus.FAILED, "手机处理文件失败，请检查可用空间后重试。"))
            }
        } catch (_: IOException) {
            // The peer or the session owner has already gone away.
        }
    }

    private fun receive(socket: Socket, input: BufferedInputStream, output: OutputStream, headers: Map<String, String>) {
        checkCode(headers["x-pair-code"])
        if (headers.containsKey("transfer-encoding")) throw HttpError(400, "请通过网页选择文件或粘贴文字发送。")
        val size = headers["content-length"]?.takeIf { it.all { c -> c in '0'..'9' } }?.toLongOrNull()
            ?: throw HttpError(411, "没有收到有效的文件大小。")
        if (size > MAX_FILE_BYTES) throw HttpError(413, "单个文件不能超过 48 MB。")
        if (size == 0L) throw HttpError(400, "文件是空的。")
        val name = decodeFileName(headers["x-filename"].orEmpty())
        val title = headers["x-document-title"]?.let { encoded ->
            val value = decodeHeader(encoded)
            if (value.isBlank() || value.length > 60 || value.any { it.isISOControl() }) {
                throw HttpError(400, "请输入 1 至 60 字的材料标题。")
            }
            value
        }
        if (!uploading.compareAndSet(false, true)) throw HttpError(503, "另一份材料正在导入，请稍后重试。")
        try {
            headers["expect"]?.let {
                if (!it.equals("100-continue", ignoreCase = true)) throw HttpError(417, "请通过浏览器重新发送。")
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            }
            val temp = File.createTempFile("upload-", ".part", staging)
            try {
                socket.soTimeout = 20_000
                val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5)
                temp.outputStream().buffered().use { file ->
                    val buffer = ByteArray(32 * 1024)
                    var remaining = size
                    while (remaining > 0) {
                        if (System.nanoTime() - deadline >= 0) throw SocketTimeoutException()
                        val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (count < 0) throw EOFException()
                        file.write(buffer, 0, count)
                        remaining -= count
                    }
                }
                if (closed.get()) return
                val imported = onUpload(name, temp, title)
                val statusCode = when (imported.status) {
                    LanUploadStatus.ADDED -> 201
                    LanUploadStatus.DUPLICATE -> 200
                    LanUploadStatus.FAILED -> 422
                }
                result(output, statusCode, imported)
            } finally {
                temp.delete()
            }
        } finally {
            uploading.set(false)
        }
    }

    @Synchronized private fun checkCode(code: String?) {
        val now = System.nanoTime()
        if (failedCodes == 0 || now - attemptsResetAt >= 0) {
            failedCodes = 0
            attemptsResetAt = now + TimeUnit.SECONDS.toNanos(60)
        }
        if (failedCodes >= 8) throw HttpError(429, "配对码尝试过多，请等一分钟再试。")
        if (code != pairCode) {
            failedCodes++
            throw HttpError(403, "配对码不正确，请查看手机上的六位数字。")
        }
    }

    companion object {
        /** Call on an I/O thread with the IPv4 address of the chosen local network interface. */
        fun start(
            address: Inet4Address,
            cacheDir: File,
            page: ByteArray,
            port: Int = 8765,
            onUpload: (name: String, file: File, displayTitle: String?) -> LanUploadResult,
        ): LanUploadServer {
            require(!address.isAnyLocalAddress && !address.isMulticastAddress)
            val staging = File(cacheDir, "lan-import")
            if (!staging.isDirectory && !staging.mkdirs()) throw IOException("无法创建接收目录")
            // After process death, the finally block for an in-flight transfer may never run.
            val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
            staging.listFiles()?.filter { it.name.startsWith("upload-") && it.name.endsWith(".part") && it.lastModified() < cutoff }
                ?.forEach { it.delete() }
            val listener = ServerSocket()
            try {
                listener.reuseAddress = true
                listener.bind(InetSocketAddress(address, port), 8)
                return LanUploadServer(listener, staging, page, onUpload).also { server ->
                    Thread(server::acceptConnections, "quandian-lan-listener").apply { isDaemon = true }.start()
                }
            } catch (e: Exception) {
                listener.close()
                throw e
            }
        }
    }
}

private class HttpError(val code: Int, message: String) : Exception(message)
private data class Request(val method: String, val path: String, val headers: Map<String, String>)

private fun readRequest(input: BufferedInputStream): Request {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
    val raw = ByteArrayOutputStream()
    var end = 0
    while (end != 0x0d0a0d0a) {
        if (System.nanoTime() - deadline >= 0) throw SocketTimeoutException()
        if (raw.size() >= 16 * 1024) throw HttpError(431, "请求信息太长。")
        val c = input.read()
        if (c == -1) throw EOFException()
        if (c !in 32..126 && c != 9 && c != 10 && c != 13) throw HttpError(400, "请求格式有误。")
        raw.write(c)
        end = (end shl 8) or c
    }
    val lines = raw.toString("US-ASCII").removeSuffix("\r\n\r\n").split("\r\n")
    val first = lines.first().split(' ')
    if (first.size != 3 || first[2] !in setOf("HTTP/1.0", "HTTP/1.1")) throw HttpError(400, "请求格式有误。")
    val headers = mutableMapOf<String, String>()
    for (line in lines.drop(1)) {
        val colon = line.indexOf(':')
        if (colon <= 0 || '\r' in line || '\n' in line) throw HttpError(400, "请求格式有误。")
        val key = line.substring(0, colon).lowercase(Locale.ROOT)
        if (!key.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) throw HttpError(400, "请求格式有误。")
        if (headers.put(key, line.substring(colon + 1).trim()) != null) throw HttpError(400, "请求头重复。")
    }
    return Request(first[0], first[1], headers)
}

private fun decodeHeader(encoded: String): String {
    val bytes = ByteArrayOutputStream()
    var index = 0
    while (index < encoded.length) {
        val c = encoded[index++]
        if (c == '%') {
            val hex = encoded.getOrNull(index)?.digitToIntOrNull(16)
            val low = encoded.getOrNull(index + 1)?.digitToIntOrNull(16)
            if (hex == null || low == null) throw HttpError(400, "文件名或标题编码有误。")
            bytes.write(hex * 16 + low)
            index += 2
        } else {
            bytes.write(c.code)
        }
    }
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (_: CharacterCodingException) {
        throw HttpError(400, "文件名或标题编码有误。")
    }
}

private fun decodeFileName(encoded: String): String {
    val name = decodeHeader(encoded)
    if (name.isBlank() || name.length > 255 || name == "." || name == ".." ||
        name.any { it.isISOControl() || it in "/\\" }) throw HttpError(400, "请使用有效的文件名。")
    return name
}

private fun result(output: OutputStream, code: Int, result: LanUploadResult) {
    val json = buildJsonObject {
        put("status", result.status.name.lowercase(Locale.ROOT))
        put("message", result.message)
    }.toString()
    respond(output, code, "application/json; charset=utf-8", json.toByteArray())
}

private fun respond(output: OutputStream, code: Int, type: String, bytes: ByteArray) {
    val reason = when (code) {
        200 -> "OK"
        201 -> "Created"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        411 -> "Length Required"
        413 -> "Content Too Large"
        417 -> "Expectation Failed"
        422 -> "Unprocessable Content"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        503 -> "Service Unavailable"
        else -> "Internal Server Error"
    }
    val headers = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
        "Cache-Control: no-store\r\nConnection: close\r\nX-Content-Type-Options: nosniff\r\n" +
        "Referrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n" +
        "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "connect-src 'self'; img-src data:; base-uri 'none'; frame-ancestors 'none'; form-action 'none'\r\n\r\n"
    output.write(headers.toByteArray(Charsets.US_ASCII))
    output.write(bytes)
    output.flush()
}
