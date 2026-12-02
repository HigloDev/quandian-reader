package app.quandian.data.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LanUploadServerTest {
    @get:Rule val temp = TemporaryFolder()
    private val address = InetAddress.getByName("127.0.0.1") as Inet4Address
    private val page = "<html>圈点导入</html>".toByteArray()
    private val added = LanUploadResult(LanUploadStatus.ADDED, "已添加到书架。")

    private fun open(receive: (String, File, String?) -> LanUploadResult): LanUploadServer =
        LanUploadServer.start(address, temp.root, page, port = 0, onUpload = receive)

    @Test fun pageAndImportUseTheOriginalUnicodeNameAndExactBytes() {
        val name = "年度总结 + 附件.md"
        val body = "# 第一段\n跨设备批改。"
        val calls = AtomicInteger(0)
        open { fileName, file, title ->
            assertEquals("原题 / 上篇", title)
            assertEquals(name, fileName)
            assertEquals(body, file.readText())
            if (calls.incrementAndGet() == 1) added else LanUploadResult(LanUploadStatus.DUPLICATE, "已在书架中。")
        }.use { server ->
            val get = server.request("GET /", emptyMap())
            assertTrue(get.startsWith("HTTP/1.1 200 "))
            assertTrue(get.endsWith(String(page)))
            assertFalse(get.contains(server.pairCode))
            val headers = uploadHeaders(server, name, body) + mapOf(
                "Origin" to server.url.removeSuffix("/"),
                "X-Document-Title" to URLEncoder.encode("原题 / 上篇", "UTF-8").replace("+", "%20"),
            )
            val response = server.request("POST /upload", headers, body)
            assertTrue(response.startsWith("HTTP/1.1 201 "))
            assertTrue(response.contains("\"status\":\"added\""))
            val second = server.request("POST /upload", headers, body)
            assertTrue(second.startsWith("HTTP/1.1 200 "))
            assertTrue(second.contains("\"status\":\"duplicate\""))
        }
        assertEquals(2, calls.get())
        assertFalse(temp.root.walk().any { it.isFile })
    }

    @Test fun invalidRequestsNeverReachTheImporter() {
        val calls = AtomicInteger(0)
        open { _, _, _ -> calls.incrementAndGet(); added }.use { server ->
            val headers = uploadHeaders(server, "test.txt", "abc")
            fun check(code: Int, changes: Map<String, String>, body: String = "") {
                val response = server.request("POST /upload", headers + changes, body)
                assertTrue(response, response.startsWith("HTTP/1.1 $code "))
            }
            check(403, mapOf("Host" to "example.invalid"))
            check(403, mapOf("Origin" to "https://example.invalid"))
            check(403, mapOf("X-Pair-Code" to ""))
            check(413, mapOf("Content-Length" to (48 * 1024 * 1024 + 1).toString()))
            check(400, mapOf("X-Filename" to "folder%2Ftest.txt"))
            check(400, mapOf("X-Filename" to "%FF.txt"))
            check(400, mapOf("X-Document-Title" to "%0D"))
            check(400, emptyMap(), "ab")
            assertTrue(server.request("GET /library", emptyMap()).startsWith("HTTP/1.1 404 "))
        }
        assertEquals(0, calls.get())
        assertFalse(temp.root.walk().any { it.isFile })
    }

    @Test fun wrongCodesAreRateLimited() {
        open { _, _, _ -> added }.use { server ->
            val headers = uploadHeaders(server, "test.txt", "a") + ("X-Pair-Code" to "bad")
            repeat(8) {
                assertTrue(server.request("POST /upload", headers).startsWith("HTTP/1.1 403 "))
            }
            assertTrue(server.request("POST /upload", headers).startsWith("HTTP/1.1 429 "))
        }
    }

    @Test fun importerFailureIsReportedAndTempIsRemoved() {
        open { _, _, _ -> LanUploadResult(LanUploadStatus.FAILED, "无法识别文件。") }.use { server ->
            val response = server.request("POST /upload", uploadHeaders(server, "test.txt", "abc"), "abc")
            assertTrue(response.startsWith("HTTP/1.1 422 "))
            assertTrue(response.contains("\"status\":\"failed\""))
            assertTrue(response.contains("无法识别文件。"))
        }
        assertFalse(temp.root.walk().any { it.isFile })
    }

    @Test fun simultaneousImportsCannotOverlapAndCloseCanBeRepeated() {
        val parsing = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = AtomicInteger(0)
        open { _, _, _ ->
            calls.incrementAndGet()
            parsing.countDown()
            check(finish.await(6, TimeUnit.SECONDS))
            added
        }.use { server ->
            val headers = uploadHeaders(server, "test.txt", "abc")
            var result = ""
            val first = Thread { result = server.request("POST /upload", headers, "abc") }.apply { start() }
            try {
                assertTrue(parsing.await(5, TimeUnit.SECONDS))
                assertTrue(server.request("POST /upload", headers, "abc").startsWith("HTTP/1.1 503 "))
            } finally {
                finish.countDown()
                first.join(5000)
            }
            assertTrue(result.startsWith("HTTP/1.1 201 "))
            server.close()
            assertTrue(runCatching { Socket(address, URI(server.url).port).use { } }.isFailure)
        }
        assertEquals(1, calls.get())
    }

    private fun uploadHeaders(server: LanUploadServer, name: String, body: String) = mapOf(
        "X-Pair-Code" to server.pairCode,
        "X-Filename" to URLEncoder.encode(name, "UTF-8").replace("+", "%20"),
        "Content-Length" to body.toByteArray().size.toString(),
    )

    private fun LanUploadServer.request(route: String, headers: Map<String, String>, body: String = ""): String {
        val port = URI(url).port
        return Socket(address, port).use { socket ->
            socket.soTimeout = 5000
            val request = buildString {
                append("$route HTTP/1.1\r\n")
                (mapOf("Host" to "127.0.0.1:$port") + headers).forEach { (key, value) ->
                    append("$key: $value\r\n")
                }
                append("\r\n")
                append(body)
            }
            socket.getOutputStream().write(request.toByteArray())
            socket.shutdownOutput()
            socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }
    }
}
