package io.github.yingdu

import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionListenersTest {
    private val listeners = SessionListeners()
    private val seen = mutableListOf<GlassesSnapshot>()
    private val observer = object : GlassesListener {
        override fun onSnapshot(value: GlassesSnapshot) { seen += value }
    }

    @Test fun reusingListenerDoesNotReviveQueuedSnapshot() {
        val connecting = GlassesSnapshot(LinkState.CONNECTING)
        val stopping = connecting.copy(disconnecting = true)
        listeners.add(observer, GlassesSnapshot())
        val old = listeners.capture { onSnapshot(connecting) }!!
        listeners.remove(observer)
        listeners.add(observer, stopping)
        listeners.add(observer, stopping)
        old.run()
        listeners.capture { onSnapshot(GlassesSnapshot()) }!!.run()
        assertEquals(listOf(GlassesSnapshot(), stopping, GlassesSnapshot()), seen)
    }

    @Test fun removingAnotherListenerInsideCallbackCancelsItsPendingDelivery() {
        val ready = GlassesSnapshot(LinkState.READY)
        listeners.add(object : GlassesListener {
            override fun onInput(input: GlassesInput) {
                listeners.remove(observer)
                listeners.add(observer, ready)
            }
        }, ready)
        listeners.add(observer, ready)
        val pending = listeners.capture { onSnapshot(GlassesSnapshot()) }!!
        listeners.capture { onInput(GlassesInput.CLICK_RIGHT) }!!.run()
        pending.run()
        val beforeShutdown = listeners.capture { onSnapshot(GlassesSnapshot()) }!!
        listeners.clear()
        beforeShutdown.run()
        assertEquals(listOf(ready, ready), seen)
    }
}
