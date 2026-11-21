package ai.engiloop.core

import ai.engiloop.core.project.GitUrls
import ai.engiloop.core.project.ProjectNames
import ai.engiloop.core.project.ZipImport
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectRulesTest {
    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { bos ->
        ZipOutputStream(bos).use { z -> entries.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    @Test fun `folder names are safe and unique`() {
        assertEquals("My-App-v2", ProjectNames.folderFor("  My App (v2) "))
        assertEquals("project", ProjectNames.folderFor("../.."))
        val root = Files.createTempDirectory("p").toFile()
        File(root, "demo").mkdirs(); File(root, "demo-2").mkdirs()
        assertEquals("demo-3", ProjectNames.uniqueFolder(root, "demo"))
    }

    @Test fun `only plain https git urls are allowed`() {
        assertTrue(GitUrls.isAllowed("https://github.com/anomalyco/opencode.git"))
        assertTrue(GitUrls.isAllowed("https://gitlab.com/group/sub/repo"))
        assertFalse(GitUrls.isAllowed("https://user:token@github.com/a/b.git"))
        assertFalse(GitUrls.isAllowed("git@github.com:a/b.git"))
        assertFalse(GitUrls.isAllowed("https://github.com/a/b; rm -rf /"))
        assertFalse(GitUrls.isAllowed("file:///etc"))
        assertEquals("opencode", GitUrls.folderName("https://github.com/anomalyco/opencode.git/"))
    }

    @Test fun `zip import extracts and flattens a single root folder`() {
        val target = Files.createTempDirectory("zip").toFile()
        val r = ZipImport.extract(zip("app-main/README.md" to "hi", "app-main/src/a.kt" to "fun a() {}").inputStream(), target)
        assertEquals(2, r.files)
        ZipImport.flattenSingleRoot(target)
        assertEquals("hi", File(target, "README.md").readText())
        assertTrue(File(target, "src/a.kt").exists())
    }

    @Test fun `zip slip and zip bombs are rejected`() {
        val t = Files.createTempDirectory("zip").toFile()
        assertFailsWith<IOException> { ZipImport.extract(zip("../evil.txt" to "x").inputStream(), t) }
        assertFailsWith<IOException> {
            ZipImport.extract(zip("big.txt" to "x".repeat(5000)).inputStream(), Files.createTempDirectory("z").toFile(), ZipImport.Limits(maxTotalBytes = 1000))
        }
    }
}
