package ai.engiloop.core

import ai.engiloop.core.engine.DataEnvelope
import ai.engiloop.core.engine.OpenCodeApi
import ai.engiloop.core.git.GitCommands
import ai.engiloop.core.git.VcsFileStatus
import ai.engiloop.core.git.VcsInfo
import ai.engiloop.core.terminal.PtyInfo
import ai.engiloop.core.terminal.PtyProtocol
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerminalGitTest {
    @Test fun `reads pty control frames`() {
        val frame = byteArrayOf(0) + """{"cursor":12345}""".toByteArray()
        assertEquals(12345L, PtyProtocol.cursorOf(frame))
        assertNull(PtyProtocol.textOf(frame))
        assertNull(PtyProtocol.cursorOf("hello".toByteArray()))
        assertEquals("héllo", PtyProtocol.textOf("héllo".toByteArray()))
        assertEquals(1, PtyProtocol.size(0, -3).rows)
    }

    @Test fun `decodes pty and vcs responses`() {
        val json = OpenCodeApi.json
        val pty = json.decodeFromString(DataEnvelope.serializer(PtyInfo.serializer()),
            """{"location":{},"data":{"id":"pty_1","title":"bash","command":"/bin/bash","args":[],"cwd":"/workspace/a","status":"running","pid":42}}""").data
        assertEquals("pty_1", pty.id)
        val info = json.decodeFromString(DataEnvelope.serializer(VcsInfo.serializer()), """{"data":{"provider":"git","branch":{"current":"main","default":"main"}}}""").data
        assertEquals("main", info.branch.current)
        val status = json.decodeFromString(DataEnvelope.serializer(ListSerializer(VcsFileStatus.serializer())),
            """{"data":[{"file":"a.kt","additions":3,"deletions":1,"status":"modified"}]}""").data
        assertEquals(3, status.single().additions)
    }

    @Test fun `validates branch names`() {
        listOf("main", "feature/login", "fix-12", "release/v1.2").forEach { assertTrue(GitCommands.validBranch(it), it) }
        listOf("", "-rf", "a..b", "a b", "x.lock", "a~1", "/a", "a/", ".hidden", "a/.b", "a@{1}", "a:b").forEach {
            assertFalse(GitCommands.validBranch(it), it)
        }
    }

    @Test fun `builds argv without a shell`() {
        assertEquals(listOf("/usr/bin/git", "-C", "/workspace/a", "commit", "-m", "Fix; rm -rf /"), GitCommands.commit("/workspace/a", " Fix; rm -rf / "))
        assertFailsWith<IllegalArgumentException> { GitCommands.commit("/w", "  ") }
        assertFailsWith<IllegalArgumentException> { GitCommands.createBranch("/w", "--upload-pack=x") }
        assertFailsWith<IllegalArgumentException> { GitCommands.setIdentity("Me", "not-an-email") }
        assertEquals(2, GitCommands.setIdentity("Me", "me@example.com").size)
        assertTrue(GitCommands.explain("fatal: Authentication failed for 'https://x'").contains("sign-in"))
    }
}
