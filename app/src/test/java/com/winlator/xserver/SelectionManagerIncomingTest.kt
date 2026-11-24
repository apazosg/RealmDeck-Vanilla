package com.winlator.xserver

import com.winlator.xconnector.XOutputStream
import com.winlator.xserver.events.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Field
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class SelectionManagerIncomingTest {
    @Test
    fun `utf8 None retries same owner as STRING and returns Latin1 ready text`() {
        val fixture = Fixture()
        val callbackValues = mutableListOf<String?>()
        fixture.manager.requestIncomingClipboardText(callbackValues::add)
        val utf8Request = fixture.requests().single()

        fixture.notify(utf8Request, fixture.manager.getUtf8StringAtom(), 0)

        assertTrue(callbackValues.isEmpty())
        val requests = fixture.requests()
        assertEquals(2, requests.size)
        val stringRequest = requests[1]
        assertEquals(Atom.internAtom("STRING"), stringRequest.target)
        assertEquals(utf8Request.property, stringRequest.property)
        assertEquals(utf8Request.timestamp, stringRequest.timestamp)

        // A late failure from the first target must not trigger another fallback.
        fixture.notify(utf8Request, fixture.manager.getUtf8StringAtom(), 0)
        assertEquals(2, fixture.requests().size)

        val expected = "WFBRIDGE:1:req:nonce:ready café"
        fixture.root.modifyProperty(
            stringRequest.property,
            stringRequest.target,
            Property.Format.BYTE_ARRAY,
            Property.Mode.REPLACE,
            expected.toByteArray(StandardCharsets.ISO_8859_1),
        )
        fixture.notify(stringRequest, stringRequest.target, stringRequest.property)

        assertEquals(listOf(expected), callbackValues)
    }

    @Test
    fun `None from STRING completes null without another conversion`() {
        val fixture = Fixture()
        val callbackValues = mutableListOf<String?>()
        fixture.manager.requestIncomingClipboardText(callbackValues::add)
        val utf8Request = fixture.requests().single()
        fixture.notify(utf8Request, fixture.manager.getUtf8StringAtom(), 0)
        val stringRequest = fixture.requests()[1]

        fixture.notify(stringRequest, stringRequest.target, 0)
        fixture.notify(stringRequest, stringRequest.target, 0)

        assertEquals(listOf(null), callbackValues)
        assertEquals(2, fixture.requests().size)
    }

    @Test
    fun `cancelled read cannot accept an old None response for a newer read`() {
        val fixture = Fixture()
        val firstCallbacks = mutableListOf<String?>()
        val firstToken = fixture.manager.requestIncomingClipboardText(firstCallbacks::add)
        val firstRequest = fixture.requests().single()
        fixture.manager.cancelIncomingClipboardText(firstToken)

        val currentCallbacks = mutableListOf<String?>()
        fixture.manager.requestIncomingClipboardText(currentCallbacks::add)
        val currentRequest = fixture.requests()[1]
        assertTrue(firstRequest.timestamp != currentRequest.timestamp)

        fixture.notify(firstRequest, fixture.manager.getUtf8StringAtom(), 0)

        assertTrue(firstCallbacks.isEmpty())
        assertTrue(currentCallbacks.isEmpty())
        assertEquals(2, fixture.requests().size)
    }

    private class Fixture {
        val root = Window(0x100, null, 0, 0, 1, 1, null)
        private val windowManager = mock(WindowManager::class.java)
        private val ownerClient = mock(XClient::class.java)
        val manager: SelectionManager

        init {
            val rootWindowField: Field = WindowManager::class.java.getField("rootWindow")
            rootWindowField.isAccessible = true
            rootWindowField.set(windowManager, root)
            manager = SelectionManager(windowManager)
            manager.setSelection(
                manager.getClipboardAtom(),
                Window(0x101, null, 0, 0, 1, 1, ownerClient),
                ownerClient,
                0,
            )
        }

        fun requests(): List<Request> {
            val captor = ArgumentCaptor.forClass(Event::class.java)
            verify(ownerClient, atLeastOnce()).sendEvent(captor.capture())
            return captor.allValues.map { event ->
                val output = XOutputStream(32)
                output.setByteOrder(ByteOrder.LITTLE_ENDIAN)
                event.send(0, output)
                val fields = output.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                fields.position(4)
                Request(
                    timestamp = fields.int,
                    target = fields.getInt(20),
                    property = fields.getInt(24),
                )
            }
        }

        fun notify(request: Request, target: Int, property: Int) {
            val event = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                .put(31).put(0).putShort(0).putInt(request.timestamp).putInt(root.id)
                .putInt(manager.getClipboardAtom()).putInt(target).putInt(property).putLong(0).array()
            manager.onIncomingSelectionNotify(ownerClient, event)
        }

        data class Request(val timestamp: Int, val target: Int, val property: Int)
    }
}
