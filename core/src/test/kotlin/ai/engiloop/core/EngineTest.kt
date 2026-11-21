package ai.engiloop.core

import ai.engiloop.core.engine.EngineEvent
import ai.engiloop.core.engine.EngineLaunchSpec
import ai.engiloop.core.engine.Provisioning
import ai.engiloop.core.engine.SseEvent
import ai.engiloop.core.engine.SseParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineTest {
    @Test fun `sse parser handles split chunks, comments, crlf and multi-line data`() {
        val events = mutableListOf<SseEvent>()
        val p = SseParser { events += it }
        p.feed(": keepalive\r\n")
        p.feed("data: {\"type\":\"session.text.delta\",")
        p.feed("\"sessionID\":\"s1\"}\r\n\r\n")
        p.feed("event: custom\nid: 7\ndata: a\ndata: b\n\n")
        assertEquals(2, events.size)
        assertEquals("session.text.delta", EngineEvent.parse(events[0].data)!!.type)
        assertEquals("s1", EngineEvent.parse(events[0].data)!!.sessionId)
        assertEquals(SseEvent("custom", "a\nb", "7"), events[1])
        val delta = EngineEvent.parse("{\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"s2\",\"delta\":\"Hi\"}}")!!
        assertEquals("s2", delta.sessionId)
        assertEquals("Hi", delta.dataString("delta"))
    }

    @Test fun `unknown or malformed events are ignored, not crashed on`() {
        assertEquals(null, EngineEvent.parse("not json"))
        assertEquals("future.event", EngineEvent.parse("{\"type\":\"future.event\",\"x\":1}")!!.type)
    }

    @Test fun `launch spec runs the official binary through proot on loopback only`() {
        val spec = EngineLaunchSpec("/lib", "/rootfs", "/engine", "/projects", "/home", "/tmp", 4567, "secret")
        val cmd = spec.command()
        assertEquals("/lib/libproot.so", cmd.first())
        assertTrue(cmd.containsAll(listOf("/opt/opencode/bin/opencode", "serve", "--hostname", "127.0.0.1", "--port", "4567")))
        assertEquals("/lib/libproot-loader.so", spec.environment()["PROOT_LOADER"])
        assertEquals("http://127.0.0.1:4567", spec.baseUrl)
    }

    @Test fun `provisioning runs bash in the guest and records a marker`() {
        val spec = EngineLaunchSpec("/lib", "/rootfs", "/engine", "/projects", "/home", "/tmp", 1, "p")
        val cmd = spec.provisionCommand()
        assertEquals(listOf("/bin/bash", "-c"), cmd.takeLast(3).take(2))
        assertTrue("apt-get install" in cmd.last())
        assertTrue(Provisioning.MARKER in cmd.last())
        assertEquals("8.8.4.4 1.0.0.1", spec.environment(listOf("8.8.4.4", "1.0.0.1"))["ENGILOOP_NAMESERVERS"])
    }
}
