package app.quandian.data.lan

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.quandian.data.repo.ImportOutcome
import app.quandian.quandian
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.BindException
import java.net.Inet4Address

data class LanImportState(
    val url: String? = null,
    val pairCode: String? = null,
    val starting: Boolean = false,
    val notice: String? = null,
    val added: Int = 0,
    val existing: Int = 0,
)

/** Owned by the visible receive screen. Each start has a fresh network subscription and pairing code. */
class LanImportSession(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val mutableState = MutableStateFlow(LanImportState())
    val state = mutableState.asStateFlow()

    private var receiver: Receiver? = null

    @Synchronized
    fun start() {
        if (receiver != null) return
        if (connectivity == null) {
            mutableState.value = LanImportState(notice = "当前设备无法访问局域网。")
            return
        }
        val next = Receiver()
        receiver = next
        mutableState.value = LanImportState(starting = true)
        // Observe the physical LAN even if a VPN is currently the default network. An offline
        // Wi-Fi network can still transfer files, so the request does not require Internet.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            connectivity.registerNetworkCallback(request, next)
            next.registered = true
            next.scope.launch {
                delay(4_000)
                synchronized(this@LanImportSession) {
                    if (receiver === next && next.network == null) {
                        stopWithNotice("请先连接有 IPv4 地址的 Wi-Fi 或有线局域网，再开启接收。")
                    }
                }
            }
        } catch (_: RuntimeException) {
            stopWithNotice("无法访问局域网。请检查网络连接和圈点的网络权限，再重新开启接收。")
        }
    }

    @Synchronized
    fun stop() {
        stopWithNotice(null)
    }

    private fun stopWithNotice(message: String?) {
        val old = receiver
        receiver = null
        old?.job?.cancel()
        old?.server?.close()
        if (old?.registered == true) connectivity?.unregisterNetworkCallback(old)
        mutableState.value = mutableState.value.copy(url = null, pairCode = null, starting = false, notice = message)
    }

    private inner class Receiver : ConnectivityManager.NetworkCallback() {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        var registered = false
        var network: Network? = null
        var boundAddress: Inet4Address? = null
        var server: LanUploadServer? = null

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val addresses = linkProperties.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>()
                .filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isMulticastAddress }
            synchronized(this@LanImportSession) {
                if (receiver !== this) return
                if (this.network != null) {
                    if (this.network == network && boundAddress !in addresses) lostNetwork()
                    return
                }
                val address = addresses.firstOrNull { it.isSiteLocalAddress } ?: addresses.firstOrNull() ?: return
                this.network = network
                boundAddress = address
                scope.launch { listen(address) }
            }
        }

        override fun onLost(network: Network) {
            synchronized(this@LanImportSession) {
                if (receiver === this && this.network == network) lostNetwork()
            }
        }

        private fun lostNetwork() {
            stopWithNotice("局域网连接已变化，接收已关闭。请重新开启，使用新的网址和接收码。")
        }

        private fun listen(address: Inet4Address) {
            try {
                val page = app.assets.open("lan-import.html").use { it.readBytes() }
                synchronized(this@LanImportSession) {
                    if (receiver !== this) return
                    val listener = try {
                        LanUploadServer.start(address, app.cacheDir, page, onUpload = ::importFile)
                    } catch (_: BindException) {
                        LanUploadServer.start(address, app.cacheDir, page, port = 0, onUpload = ::importFile)
                    }
                    server = listener
                    mutableState.value = LanImportState(url = listener.url, pairCode = listener.pairCode)
                }
            } catch (_: Exception) {
                synchronized(this@LanImportSession) {
                    if (receiver === this) stopWithNotice("无法开启接收。请检查网络连接后重试。")
                }
            }
        }

        private fun importFile(name: String, file: File, displayTitle: String?): LanUploadResult {
            val result = try {
                runBlocking(job) {
                    ensureActive()
                    val bytes = file.readBytes()
                    ensureActive()
                    // The repository serializes commits, reuses identical originals and keeps both
                    // versions of a name collision. Local and LAN imports share these guarantees.
                    when (val outcome = app.quandian.documents.importBytes(name, bytes, displayTitle = displayTitle)) {
                        is ImportOutcome.Added -> when {
                            outcome.existing -> LanUploadResult(LanUploadStatus.DUPLICATE, "相同内容已在书架。")
                            outcome.name != name -> LanUploadResult(LanUploadStatus.ADDED, "已保留同名副本 · ${outcome.name}")
                            else -> LanUploadResult(LanUploadStatus.ADDED, "已加入书架。")
                        }
                        is ImportOutcome.Failed -> LanUploadResult(LanUploadStatus.FAILED, "${outcome.step.label}失败 · ${outcome.detail}")
                        ImportOutcome.Canceled -> LanUploadResult(LanUploadStatus.FAILED, "导入已取消。")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                LanUploadResult(LanUploadStatus.FAILED, "手机无法读取或保存这份文件。")
            }
            synchronized(this@LanImportSession) {
                if (receiver === this) {
                    val previous = mutableState.value
                    mutableState.value = previous.copy(
                        notice = "$name · ${result.message}",
                        added = previous.added + if (result.status == LanUploadStatus.ADDED) 1 else 0,
                        existing = previous.existing + if (result.status == LanUploadStatus.DUPLICATE) 1 else 0,
                    )
                }
            }
            return result
        }
    }
}
