package ai.engiloop.core

import ai.engiloop.core.engine.DataEnvelope
import ai.engiloop.core.engine.OpenCodeApi
import ai.engiloop.core.extensions.CommandLine
import ai.engiloop.core.extensions.ConfigFileException
import ai.engiloop.core.extensions.McpServerSpec
import ai.engiloop.core.extensions.McpStatus
import ai.engiloop.core.extensions.OpenCodeConfig
import ai.engiloop.core.extensions.PluginInfo
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtensionsTest {
    private val existing = """
    {
      "${'$'}schema": "https://opencode.ai/config.json",
      "model": "anthropic/claude-sonnet",
      "mcp": {"timeout": {"startup": 5000}, "servers": {
        "docs": {"type": "remote", "url": "https://mcp.example.com", "oauth": false, "timeout": {"execution": 9000}}
      }},
      "plugins": ["opencode-a@1.0.0"]
    }
    """.trimIndent()

    @Test fun `adds and edits servers without losing other config`() {
        var c = OpenCodeConfig.parse(existing)
        c = OpenCodeConfig.withServer(c, McpServerSpec("fs", remote = false, command = listOf("npx", "-y", "@modelcontextprotocol/server-filesystem", "/workspace"), environment = mapOf("A" to "1")))
        c = OpenCodeConfig.withServer(c, McpServerSpec("docs", remote = true, url = "https://mcp.example.com/v2", enabled = false))
        val back = OpenCodeConfig.parse(OpenCodeConfig.render(c))
        assertEquals(JsonPrimitive("anthropic/claude-sonnet"), back["model"])
        val servers = OpenCodeConfig.servers(back)
        assertEquals(listOf("docs", "fs"), servers.map { it.name })
        assertEquals("https://mcp.example.com/v2", servers[0].url)
        assertFalse(servers[0].enabled)
        assertEquals(listOf("npx", "-y", "@modelcontextprotocol/server-filesystem", "/workspace"), servers[1].command)
        assertEquals(mapOf("A" to "1"), servers[1].environment)
        val docs = ((back["mcp"] as JsonObject)["servers"] as JsonObject)["docs"] as JsonObject
        assertEquals(JsonPrimitive(false), docs["oauth"], "fields EngiLoop does not edit are kept")
        assertTrue("timeout" in docs)
        assertTrue("timeout" in (back["mcp"] as JsonObject))
        val removed = OpenCodeConfig.withoutServer(back, "fs")
        assertEquals(listOf("docs"), OpenCodeConfig.servers(removed).map { it.name })
    }

    @Test fun `edits plugin list`() {
        var c = OpenCodeConfig.parse(existing)
        c = OpenCodeConfig.withPlugin(c, "@scope/plugin-b@latest")
        c = OpenCodeConfig.withPlugin(c, "@scope/plugin-b@latest")
        assertEquals(listOf("opencode-a@1.0.0", "@scope/plugin-b@latest"), OpenCodeConfig.plugins(c))
        assertEquals(listOf("@scope/plugin-b@latest"), OpenCodeConfig.plugins(OpenCodeConfig.withoutPlugin(c, "opencode-a@1.0.0")))
        assertTrue(OpenCodeConfig.validPackage("opencode-wakatime"))
        assertTrue(OpenCodeConfig.validPackage("@scope/x@^1.2.0"))
        assertFalse(OpenCodeConfig.validPackage("../../evil"))
        assertFalse(OpenCodeConfig.validPackage("x; rm -rf /"))
    }

    @Test fun `empty and broken files`() {
        assertEquals(emptyList(), OpenCodeConfig.servers(OpenCodeConfig.parse(null)))
        assertFailsWith<ConfigFileException> { OpenCodeConfig.parse("{ // comment\n }") }
        assertFalse(OpenCodeConfig.validName("bad name"))
        assertTrue(OpenCodeConfig.validName("git-hub_2"))
    }

    @Test fun `splits command lines`() {
        assertEquals(listOf("npx", "-y", "pkg", "/a b", "it's", ""), CommandLine.split("""npx  -y pkg "/a b" 'it'\''s' """""))
        assertEquals(listOf("a\"b"), CommandLine.split("""a\"b"""))
        assertFailsWith<IllegalArgumentException> { CommandLine.split("'open") }
        val args = listOf("uvx", "mcp-server-git", "--repository", "/workspace/my app")
        assertEquals(args, CommandLine.split(CommandLine.join(args)))
        assertEquals(mapOf("TOKEN" to "a=b", "X" to "1"), CommandLine.pairs("TOKEN=a=b\n\nX = 1\nnoequals"))
    }

    @Test fun `decodes mcp and plugin status`() {
        val json = OpenCodeApi.json
        val mcp = json.decodeFromString(DataEnvelope.serializer(ListSerializer(McpStatus.serializer())),
            """{"location":{},"data":[{"name":"docs","status":{"status":"needs_auth","error":"Sign in"},"integrationID":"mcp:docs"},{"name":"fs","status":{"status":"connected"},"title":"Filesystem"}]}""").data
        assertEquals("needs_auth", mcp[0].status.status)
        assertEquals("Filesystem", mcp[1].title)
        val plugins = json.decodeFromString(DataEnvelope.serializer(ListSerializer(PluginInfo.serializer())),
            """{"data":[{"id":"a","source":{"type":"package","target":"opencode-a","version":"1.0.0","outdated":true},"features":{"server":true},"state":{"status":"active"}},
                        {"source":{"type":"builtin"},"features":{},"state":{"status":"failed","error":"boom"}}]}""").data
        assertEquals(true, plugins[0].source.outdated)
        assertEquals("boom", plugins[1].state.error)
    }
}
