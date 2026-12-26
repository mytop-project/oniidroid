package dev.droidtop.hostbridge

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostedOutputsTest {
    private class Endpoint : HostedOutputEndpoint {
        var reply = HostedOutputResult(true, "HEADLESS-2", "")
        val calls = mutableListOf<String>()
        override suspend fun create(width: Int, height: Int, x: Int, scale: Double): HostedOutputResult {
            calls += "create:$width,$height,$x,$scale"
            return reply
        }
        override suspend fun configure(name: String, width: Int, height: Int, x: Int, scale: Double): HostedOutputResult {
            calls += "configure:$name,$width,$height,$x,$scale"
            return reply
        }
        override suspend fun remove(name: String): HostedOutputResult {
            calls += "remove:$name"
            return reply
        }
        override fun stopPresenting(name: String) { calls += "stop:$name" }
    }

    @Test fun `hosted output is named only after a successful create`() = runBlocking {
        val endpoint = Endpoint()
        val outputs = HostedOutputs(endpoint)
        assertEquals("HEADLESS-2", outputs.create(800, 600, 0.75, 960))
        assertEquals(listOf("create:800,600,960,0.75"), endpoint.calls)
        endpoint.reply = HostedOutputResult(false, "", "limit")
        assertNull(outputs.create(800, 600, 1.0, 960))
        endpoint.reply = HostedOutputResult(true, "", "")
        assertNull(outputs.create(800, 600, 1.0, 960))
    }

    @Test fun `reconfiguration requires exact named acknowledgement`() = runBlocking {
        val endpoint = Endpoint()
        val outputs = HostedOutputs(endpoint)
        assertTrue(outputs.place("HEADLESS-2", 640, 480, 0.5, 960))
        assertFalse(outputs.resizePrimary("HEADLESS-1", 960, 540, 1.0))
        endpoint.reply = HostedOutputResult(true, "HEADLESS-1", "")
        assertTrue(outputs.resizePrimary("HEADLESS-1", 960, 540, 1.0))
        assertEquals(listOf(
            "configure:HEADLESS-2,640,480,960,0.5",
            "configure:HEADLESS-1,960,540,0,1.0",
            "configure:HEADLESS-1,960,540,0,1.0",
        ), endpoint.calls)
    }

    @Test fun `refused or mismatched removal never stops the live surface`() = runBlocking {
        val endpoint = Endpoint()
        val outputs = HostedOutputs(endpoint)
        endpoint.reply = HostedOutputResult(false, "HEADLESS-2", "last output")
        assertFalse(outputs.unplug("HEADLESS-2"))
        endpoint.reply = HostedOutputResult(true, "HEADLESS-1", "")
        assertFalse(outputs.unplug("HEADLESS-2"))
        endpoint.reply = HostedOutputResult(true, "HEADLESS-2", "")
        assertTrue(outputs.unplug("HEADLESS-2"))
        assertEquals(listOf("remove:HEADLESS-2", "remove:HEADLESS-2", "remove:HEADLESS-2", "stop:HEADLESS-2"), endpoint.calls)
    }
}
