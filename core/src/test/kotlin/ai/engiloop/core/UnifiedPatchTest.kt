package ai.engiloop.core

import ai.engiloop.core.editor.UnifiedPatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UnifiedPatchTest {
    private val before = (1..20).joinToString("\n", postfix = "\n") { "line $it" }
    private val after = before.replace("line 3\n", "line three\n").replace("line 15\n", "").replace("line 20\n", "line 20\nline 21\n")
    private val patch = """
        diff --git a/f.txt b/f.txt
        index 111..222 100644
        --- a/f.txt
        +++ b/f.txt
        @@ -1,6 +1,6 @@
         line 1
         line 2
        -line 3
        +line three
         line 4
         line 5
         line 6
        @@ -12,9 +12,9 @@
         line 12
         line 13
         line 14
        -line 15
         line 16
         line 17
         line 18
         line 19
         line 20
        +line 21
    """.trimIndent()

    @Test fun `rebuilds original from modified text`() {
        assertEquals(before, UnifiedPatch.original(after, patch))
    }

    @Test fun `keeps crlf line endings`() {
        assertEquals(before.replace("\n", "\r\n"), UnifiedPatch.original(after.replace("\n", "\r\n"), patch))
    }

    @Test fun `added file has empty original`() {
        val p = "--- /dev/null\n+++ b/new.txt\n@@ -0,0 +1,2 @@\n+a\n+b\n"
        assertEquals("", UnifiedPatch.original("a\nb\n", p))
    }

    @Test fun `deleted file original is the removed lines`() {
        val p = "--- a/old.txt\n+++ /dev/null\n@@ -1,2 +0,0 @@\n-a\n-b\n"
        assertEquals("a\nb", UnifiedPatch.original("", p))
    }

    @Test fun `returns null when text no longer matches`() {
        assertNull(UnifiedPatch.original(after.replace("line three", "edited again"), patch))
    }
}
