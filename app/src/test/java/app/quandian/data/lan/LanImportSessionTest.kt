package app.quandian.data.lan

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LanImportSessionTest {
    @Test
    fun lostLanAndLateCallbacksAreScopedToOneReception() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val registrations = shadowOf(manager).networkCallbacks
        val session = LanImportSession(context)
        val network = ShadowNetwork.newInstance(42)
        // Android normally constructs LinkAddress from network service data.
        val address = LinkAddress::class.java.getConstructor(String::class.java).newInstance("192.0.2.9/24")
        val properties = LinkProperties().apply { setLinkAddresses(listOf(address)) }
        try {
            session.start()
            session.start()
            val first = registrations.single()
            // Deliver the loss before the worker can open a socket for this synthetic address.
            synchronized(session) {
                first.onLinkPropertiesChanged(network, properties)
                first.onLost(network)
            }
            assertTrue(registrations.isEmpty())
            assertFalse(session.state.value.starting)
            assertNull(session.state.value.url)
            assertNull(session.state.value.pairCode)
            assertTrue(session.state.value.notice.orEmpty().contains("连接已变化"))

            session.start()
            first.onLinkPropertiesChanged(network, properties)
            first.onLost(network)
            assertTrue(session.state.value.starting)
            assertTrue(registrations.single() !== first)
        } finally {
            session.stop()
        }
        assertTrue(registrations.isEmpty())
    }
}
