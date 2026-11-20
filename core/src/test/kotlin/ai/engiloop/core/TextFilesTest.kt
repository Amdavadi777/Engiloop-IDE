package ai.engiloop.core

import ai.engiloop.core.editor.OpenResult
import ai.engiloop.core.editor.TextFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TextFilesTest {
    private val dir = Files.createTempDirectory("textfiles").toFile()

    @Test fun `round trips utf8 with crlf and bom`() {
        val f = dir.resolve("a.kt")
        TextFiles.write(f, "fun main() {\r\n  println(\"héllo ✓\")\r\n}\r\n", keepBom = true)
        val r = assertIs<OpenResult.Text>(TextFiles.read(f))
        assertTrue(r.hadBom)
        assertEquals("fun main() {\r\n  println(\"héllo ✓\")\r\n}\r\n", r.text)
        assertEquals(listOf("a.kt"), dir.list()!!.toList(), "temp file must not be left behind")
    }

    @Test fun `refuses binary and invalid utf8`() {
        val bin = dir.resolve("x.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0, 0x47)) }
        assertIs<OpenResult.Binary>(TextFiles.read(bin))
        val latin1 = dir.resolve("l.txt").apply { writeBytes(byteArrayOf(0x63, 0xE9.toByte(), 0x74)) }
        assertIs<OpenResult.Binary>(TextFiles.read(latin1))
    }

    @Test fun `refuses large files`() {
        val f = dir.resolve("big.txt").apply { writeText("x".repeat(2000)) }
        val r = assertIs<OpenResult.TooLarge>(TextFiles.read(f, limit = 1000))
        assertEquals(2000, r.bytes)
    }

    @Test fun `overwrites existing file`() {
        val f = dir.resolve("b.txt").apply { writeText("old") }
        TextFiles.write(f, "new")
        assertEquals("new", f.readText())
    }
}
