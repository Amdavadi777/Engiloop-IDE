package ai.engiloop.core

import ai.engiloop.core.chat.ChatItem
import ai.engiloop.core.chat.ChatReducer
import ai.engiloop.core.chat.ChatState
import ai.engiloop.core.chat.ToolStatus
import ai.engiloop.core.engine.EngineEvent
import ai.engiloop.core.engine.OpenCodeApi
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatReducerTest {
    private fun ev(type: String, data: String) = EngineEvent.parse("""{"type":"$type","id":"e-${type.hashCode()}","data":$data}""")!!
    private fun run(vararg events: EngineEvent) = events.fold(ChatState(), ChatReducer::reduce)

    @Test fun `streams text, runs a tool, ends execution`() {
        val s = run(
            ev("session.execution.started", """{"sessionID":"s"}"""),
            ev("session.text.delta", """{"sessionID":"s","assistantMessageID":"m1","ordinal":0,"delta":"Reading "}"""),
            ev("session.text.delta", """{"sessionID":"s","assistantMessageID":"m1","ordinal":0,"delta":"the file."}"""),
            ev("session.tool.input.started", """{"sessionID":"s","assistantMessageID":"m1","id":"t1","name":"read"}"""),
            ev("session.tool.called", """{"sessionID":"s","assistantMessageID":"m1","id":"t1","input":{"path":"a.kt"},"executed":true}"""),
            ev("session.tool.success", """{"sessionID":"s","assistantMessageID":"m1","id":"t1","content":[{"type":"text","text":"fun a() {}"}],"executed":true}"""),
            ev("session.step.ended", """{"sessionID":"s","assistantMessageID":"m1","finish":"stop","files":["a.kt"]}"""),
            ev("session.execution.succeeded", """{"sessionID":"s"}"""),
        )
        assertFalse(s.running)
        assertEquals("Reading the file.", (s.items[0] as ChatItem.AssistantText).text)
        val tool = s.items[1] as ChatItem.Tool
        assertEquals("read", tool.name)
        assertEquals(ToolStatus.DONE, tool.status)
        assertEquals("""{"path":"a.kt"}""", tool.input)
        assertEquals("fun a() {}", tool.output)
        assertEquals(listOf("a.kt"), s.changedFiles)
    }

    @Test fun `permission request is pending until replied`() {
        var s = run(ev("permission.asked", """{"id":"p1","sessionID":"s","action":"bash","resources":["rm -rf build"],"message":"Run command?"}"""))
        assertEquals(1, s.pendingPermissions.size)
        s = ChatReducer.reduce(s, ev("permission.replied", """{"id":"p1","sessionID":"s","decision":"once"}"""))
        assertTrue(s.pendingPermissions.isEmpty())
    }

    @Test fun `failures surface the engine's own error`() {
        val s = run(
            ev("session.tool.failed", """{"sessionID":"s","assistantMessageID":"m","id":"t","error":{"type":"ToolError","message":"no such file"},"content":[]}"""),
            ev("session.execution.failed", """{"sessionID":"s","error":{"type":"ProviderError","message":"401 invalid key"}}"""),
        )
        assertEquals("ToolError: no such file", (s.items[0] as ChatItem.Tool).error)
        assertEquals("ProviderError: 401 invalid key", (s.items[1] as ChatItem.Error).message)
    }

    @Test fun `unknown events change nothing`() {
        val s = run(ev("some.future.event", """{"x":1}"""))
        assertEquals(ChatState(), s)
    }

    @Test fun `history rebuilds user, text and tool rows`() {
        val json = """[
          {"type":"user","id":"u1","text":"Fix the bug","time":{"created":1}},
          {"type":"assistant","id":"a1","content":[
             {"type":"text","text":"Done."},
             {"type":"tool","id":"t9","name":"edit","executed":true,"state":{"status":"completed","input":{"path":"x"},"content":[{"type":"text","text":"ok"}]}}
          ]}
        ]"""
        val s = ChatReducer.fromHistory(OpenCodeApi.json.parseToJsonElement(json) as JsonArray)
        assertEquals(ChatItem.User("u1", "Fix the bug"), s.items[0])
        assertEquals("Done.", (s.items[1] as ChatItem.AssistantText).text)
        assertEquals(ToolStatus.DONE, (s.items[2] as ChatItem.Tool).status)
    }
}
