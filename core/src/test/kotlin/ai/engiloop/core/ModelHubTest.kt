package ai.engiloop.core

import ai.engiloop.core.engine.DataEnvelope
import ai.engiloop.core.engine.OpenCodeApi
import ai.engiloop.core.models.AuthMethod
import ai.engiloop.core.models.Connection
import ai.engiloop.core.models.IntegrationParser
import ai.engiloop.core.models.ModelCatalog
import ai.engiloop.core.models.ModelFilter
import ai.engiloop.core.models.ModelInfo
import ai.engiloop.core.models.ProviderInfo
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelHubTest {
    private val json = OpenCodeApi.json

    // Shaped like the engine's /api/model response (Location.response wrapper).
    private val modelsJson = """
    {"location":{"directory":"/workspace/app"},"data":[
     {"id":"claude-sonnet","modelID":"claude-sonnet","providerID":"anthropic","name":"Claude Sonnet","family":"claude",
      "capabilities":{"tools":true,"input":["text","image"],"output":["text"]},"variants":[{"id":"high"}],
      "time":{"released":1750000000},"cost":[{"input":3,"output":15,"cache":{"read":0.3,"write":3.75}}],
      "status":"active","enabled":true,"limit":{"context":200000,"output":64000},"headers":{"x":"y"}},
     {"id":"big-free","modelID":"big-free","providerID":"opencode","name":"Big Free","capabilities":{"tools":true,"input":["text"],"output":["text"]},
      "variants":[],"time":{"released":1760000000},"cost":[{"input":0,"output":0,"cache":{"read":0,"write":0}}],
      "status":"beta","enabled":true,"limit":{"context":128000,"output":8192}},
     {"id":"old","modelID":"old","providerID":"anthropic","name":"Old","capabilities":{"tools":false,"input":["text"],"output":["text"]},
      "variants":[],"time":{"released":1600000000},"cost":[],"status":"deprecated","enabled":true,"limit":{"context":9000,"output":4096}},
     {"id":"img","modelID":"img","providerID":"openai","name":"Image","type":"image","capabilities":{"tools":false,"input":["text"],"output":["image"]},
      "variants":[],"time":{"released":1},"cost":[],"status":"active","enabled":true,"limit":{"context":0,"output":0}}
    ]}""".trimIndent()

    private val models = json.decodeFromString(DataEnvelope.serializer(ListSerializer(ModelInfo.serializer())), modelsJson).data

    @Test fun `decodes engine models and filters`() {
        assertEquals(4, models.size)
        val sonnet = models.first()
        assertTrue(sonnet.vision)
        assertEquals("anthropic/claude-sonnet", sonnet.key)
        assertEquals(listOf("claude-sonnet", "big-free"), ModelCatalog.filter(models, ModelFilter()).map { it.id })
        assertEquals(listOf("big-free"), ModelCatalog.filter(models, ModelFilter(freeOnly = true)).map { it.id })
        assertEquals(listOf("claude-sonnet"), ModelCatalog.filter(models, ModelFilter(visionOnly = true)).map { it.id })
        assertEquals(listOf("claude-sonnet"), ModelCatalog.filter(models, ModelFilter(query = "anthropic son")).map { it.id })
        assertEquals(listOf("claude-sonnet", "big-free", "old"),
            ModelCatalog.filter(models, ModelFilter(toolsOnly = false, includeDeprecated = true)).map { it.id })
    }

    @Test fun `groups by provider name and formats`() {
        val groups = ModelCatalog.grouped(models.take(3), listOf(ProviderInfo("anthropic", "Anthropic"), ProviderInfo("opencode", "OpenCode Zen")))
        assertEquals(listOf("Anthropic", "OpenCode Zen"), groups.map { it.first })
        assertEquals(listOf("claude-sonnet", "old"), groups[0].second.map { it.id })
        assertEquals("200K", ModelCatalog.formatContext(200_000))
        assertEquals("1.05M", ModelCatalog.formatContext(1_048_576))
        assertEquals("$3 in / $15 out per 1M tokens", ModelCatalog.formatCost(models[0]))
        assertEquals("Free", ModelCatalog.formatCost(models[1]))
        assertNull(ModelCatalog.formatCost(models[2]))
    }

    @Test fun `parses model keys`() {
        assertEquals("anthropic", ModelCatalog.parseKey("anthropic/claude-sonnet")?.providerID)
        assertEquals("meta/llama-3", ModelCatalog.parseKey("openrouter/meta/llama-3")?.id)
        assertNull(ModelCatalog.parseKey("nope"))
        assertNull(ModelCatalog.parseKey("x/"))
    }

    @Test fun `parses integrations without reading secrets`() {
        val items = json.decodeFromString(ListSerializer(JsonElement.serializer()), """
        [{"id":"anthropic","name":"Anthropic","methods":[
            {"type":"oauth","id":"claude-pro","label":"Claude Pro/Max"},
            {"type":"key","label":"API key","form":[{"key":"region","type":"string","title":"Region","options":[{"value":"us","label":"US"}],"required":true}]},
            {"type":"env","names":["ANTHROPIC_API_KEY"]},
            {"type":"future-thing","id":"x"}],
          "connections":[{"type":"credential","id":"crd_1","label":"Work","method":"key","status":{"status":"needs_auth","message":"Sign in again"}}]},
         {"id":"github","name":"GitHub MCP","metadata":{"source":"mcp"},"methods":[{"type":"command","id":"gh","label":"gh auth","command":["gh","auth","login"]}],"connections":[]}]
        """)
        val list = IntegrationParser.parse(items)
        val a = list[0]
        assertEquals(3, a.methods.size, "unknown method types are skipped, not guessed")
        assertIs<AuthMethod.OAuth>(a.methods[0])
        val key = assertIs<AuthMethod.Key>(a.methods[1])
        assertEquals(listOf("us" to "US"), key.fields.single().options)
        assertEquals("Sign in again", assertIs<Connection.Credential>(a.connections.single()).needsAuth)
        assertTrue(a.connected)
        assertTrue(list[1].fromMcp)
        assertEquals(listOf("gh", "auth", "login"), assertIs<AuthMethod.Command>(list[1].methods.single()).command)
    }

    @Test fun `builds form answers`() {
        val fields = assertIs<AuthMethod.Key>(IntegrationParser.parse(json.decodeFromString(ListSerializer(JsonElement.serializer()), """
          [{"id":"x","name":"X","methods":[{"type":"key","form":[
            {"key":"region","type":"string","required":true},{"key":"port","type":"integer"},
            {"key":"beta","type":"boolean"},{"key":"scopes","type":"multiselect","options":[]}]}],"connections":[]}]"""))[0].methods[0]).fields
        val values = mapOf("region" to " eu ", "port" to "443", "beta" to "true", "scopes" to "a, b")
        val ans = IntegrationParser.answer(fields, values)!!
        assertEquals(JsonPrimitive("eu"), ans["region"])
        assertEquals(JsonPrimitive(443.0), ans["port"])
        assertEquals(JsonPrimitive(true), ans["beta"])
        assertEquals(JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))), ans["scopes"])
        assertEquals(listOf("region"), IntegrationParser.missing(fields, emptyMap()).map { it.key })
        assertNull(IntegrationParser.answer(fields, emptyMap()))
    }
}
