package ai.engiloop.core.chat

import ai.engiloop.core.engine.EngineEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One rendered row of the agent conversation. Built only from engine data, never invented. */
sealed interface ChatItem {
    val key: String

    data class User(val id: String, val text: String) : ChatItem { override val key = "u:$id" }
    data class AssistantText(val messageId: String, val ordinal: Int, val text: String) : ChatItem { override val key = "t:$messageId:$ordinal" }
    data class Reasoning(val messageId: String, val ordinal: Int, val text: String) : ChatItem { override val key = "r:$messageId:$ordinal" }
    data class Tool(
        val id: String,
        val name: String,
        val status: ToolStatus,
        val input: String = "",
        val output: String = "",
        val error: String? = null,
    ) : ChatItem { override val key = "tool:$id" }
    data class Permission(
        val id: String,
        val action: String,
        val resources: List<String>,
        val message: String?,
        val decision: String? = null,
    ) : ChatItem { override val key = "perm:$id" }
    data class StepSummary(val messageId: String, val files: List<String>, val finish: String?) : ChatItem { override val key = "step:$messageId" }
    data class Error(val id: String, val message: String) : ChatItem { override val key = "err:$id" }
}

enum class ToolStatus { STREAMING, RUNNING, DONE, FAILED }

data class ChatState(
    val items: List<ChatItem> = emptyList(),
    /** True between session.execution.started and its end event. Drives the Cancel button. */
    val running: Boolean = false,
    val revertStaged: Boolean = false,
) {
    val pendingPermissions get() = items.filterIsInstance<ChatItem.Permission>().filter { it.decision == null }
    val changedFiles get() = items.filterIsInstance<ChatItem.StepSummary>().flatMap { it.files }.distinct()
}

/**
 * Pure fold of OpenCode events (and message history) into [ChatState]. Unknown event types
 * leave the state untouched, so a newer engine never breaks the UI.
 */
object ChatReducer {
    fun reduce(s: ChatState, e: EngineEvent): ChatState {
        val d = e.data ?: return s
        fun str(k: String) = (d[k] as? JsonPrimitive)?.contentOrNull
        fun int(k: String) = str(k)?.toIntOrNull() ?: 0
        val msg = str("assistantMessageID") ?: ""
        return when (e.type) {
            "session.execution.started" -> s.copy(running = true)
            "session.execution.succeeded", "session.execution.interrupted", "session.idle" -> s.copy(running = false)
            "session.execution.failed" -> s.copy(running = false).add(ChatItem.Error(e.raw.id(), errorText(d["error"])))
            "session.text.delta" -> s.appendText(msg, int("ordinal"), str("delta").orEmpty(), reasoning = false)
            "session.reasoning.delta" -> s.appendText(msg, int("ordinal"), str("delta").orEmpty(), reasoning = true)
            "session.tool.input.started" -> s.upsertTool(str("id") ?: return s) { it ?: ChatItem.Tool(str("id")!!, str("name") ?: "tool", ToolStatus.STREAMING) }
            "session.tool.input.delta" -> s.upsertTool(str("id") ?: return s) { t -> t?.copy(input = (t.input + str("delta").orEmpty()).takeLast(4000)) }
            "session.tool.called" -> s.upsertTool(str("id") ?: return s) { t ->
                (t ?: ChatItem.Tool(str("id")!!, "tool", ToolStatus.RUNNING)).copy(status = ToolStatus.RUNNING, input = compact(d["input"]))
            }
            "session.tool.success" -> s.upsertTool(str("id") ?: return s) { t ->
                (t ?: ChatItem.Tool(str("id")!!, "tool", ToolStatus.DONE)).copy(status = ToolStatus.DONE, output = contentText(d["content"]))
            }
            "session.tool.failed" -> s.upsertTool(str("id") ?: return s) { t ->
                (t ?: ChatItem.Tool(str("id")!!, "tool", ToolStatus.FAILED)).copy(status = ToolStatus.FAILED, error = errorText(d["error"]), output = contentText(d["content"]))
            }
            "permission.asked" -> s.add(
                ChatItem.Permission(str("id") ?: return s, str("action") ?: "permission", strings(d["resources"]), str("message")),
            )
            "permission.replied" -> s.copy(items = s.items.map {
                if (it is ChatItem.Permission && it.id == (str("id") ?: str("requestID"))) it.copy(decision = str("decision") ?: str("reply") ?: "answered") else it
            })
            "session.step.ended" -> {
                val files = strings(d["files"])
                if (files.isEmpty() && str("finish") != "error") s else s.add(ChatItem.StepSummary(msg, files, str("finish")))
            }
            "session.revert.staged" -> s.copy(revertStaged = true)
            "session.revert.cleared", "session.revert.committed" -> s.copy(revertStaged = false)
            else -> s
        }
    }

    /** Rebuilds a conversation from GET /api/session/{id}/message (Session.Message.Info list). */
    fun fromHistory(messages: List<JsonElement>): ChatState {
        val items = mutableListOf<ChatItem>()
        messages.filterIsInstance<JsonObject>().forEach { m ->
            val id = (m["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            when ((m["type"] as? JsonPrimitive)?.contentOrNull) {
                "user" -> items += ChatItem.User(id, (m["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                "assistant" -> {
                    (m["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEachIndexed { i, part ->
                        when ((part["type"] as? JsonPrimitive)?.contentOrNull) {
                            "text" -> items += ChatItem.AssistantText(id, i, (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                            "reasoning" -> items += ChatItem.Reasoning(id, i, (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                            "tool" -> {
                                val state = part["state"] as? JsonObject
                                val status = when ((state?.get("status") as? JsonPrimitive)?.contentOrNull) {
                                    "completed" -> ToolStatus.DONE
                                    "error" -> ToolStatus.FAILED
                                    "running" -> ToolStatus.RUNNING
                                    else -> ToolStatus.STREAMING
                                }
                                items += ChatItem.Tool(
                                    (part["id"] as? JsonPrimitive)?.contentOrNull ?: "$id:$i",
                                    (part["name"] as? JsonPrimitive)?.contentOrNull ?: "tool",
                                    status,
                                    input = compact(state?.get("input")),
                                    output = contentText(state?.get("content")),
                                    error = state?.get("error")?.let(::errorText),
                                )
                            }
                        }
                    }
                    m["error"]?.let { items += ChatItem.Error("$id:error", errorText(it)) }
                }
            }
        }
        return ChatState(items)
    }

    private fun ChatState.add(item: ChatItem) = if (items.any { it.key == item.key }) this else copy(items = items + item)

    private fun ChatState.appendText(messageId: String, ordinal: Int, delta: String, reasoning: Boolean): ChatState {
        val key = (if (reasoning) "r:" else "t:") + "$messageId:$ordinal"
        val i = items.indexOfFirst { it.key == key }
        if (i < 0) return copy(items = items + if (reasoning) ChatItem.Reasoning(messageId, ordinal, delta) else ChatItem.AssistantText(messageId, ordinal, delta))
        val updated = when (val it = items[i]) {
            is ChatItem.AssistantText -> it.copy(text = it.text + delta)
            is ChatItem.Reasoning -> it.copy(text = it.text + delta)
            else -> it
        }
        return copy(items = items.toMutableList().also { l -> l[i] = updated })
    }

    private fun ChatState.upsertTool(id: String, f: (ChatItem.Tool?) -> ChatItem.Tool?): ChatState {
        val i = items.indexOfFirst { it.key == "tool:$id" }
        val next = f(if (i >= 0) items[i] as ChatItem.Tool else null) ?: return this
        return copy(items = if (i >= 0) items.toMutableList().also { it[i] = next } else items + next)
    }

    private fun JsonObject.id() = (this["id"] as? JsonPrimitive)?.contentOrNull ?: hashCode().toString()

    private fun strings(e: JsonElement?) = (e as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun compact(e: JsonElement?): String = e?.toString()?.take(2000).orEmpty().let { if (it == "null") "" else it }

    private fun contentText(e: JsonElement?): String = (e as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .mapNotNull { (it["text"] as? JsonPrimitive)?.contentOrNull }.joinToString("\n").take(6000)

    private fun errorText(e: JsonElement?): String = when (e) {
        is JsonObject -> listOfNotNull((e["type"] as? JsonPrimitive)?.contentOrNull, (e["message"] as? JsonPrimitive)?.contentOrNull).joinToString(": ")
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        else -> "Unknown error"
    }.ifBlank { "Unknown error" }
}
