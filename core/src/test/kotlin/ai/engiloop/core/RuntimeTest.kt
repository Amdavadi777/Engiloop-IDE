package ai.engiloop.core

import ai.engiloop.core.runtime.DefaultManifest
import ai.engiloop.core.runtime.DirectorySink
import ai.engiloop.core.runtime.ManifestValidator
import ai.engiloop.core.runtime.ResumePlan
import ai.engiloop.core.runtime.Sha256
import ai.engiloop.core.runtime.TarExtractor
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeTest {
    @Test fun `sha256 of known input`() =
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.of("abc".byteInputStream()))

    @Test fun `default manifest is fully pinned`() {
        val problems = ManifestValidator.problems(DefaultManifest.load())
        assertTrue(problems.isEmpty(), problems.toString())
    }

    /** Optional: ENGILOOP_REAL_ROOTFS_TGZ points at the Ubuntu base tarball. */
    @Test fun `real ubuntu base matches manifest and extracts with links`() {
        val path = System.getenv("ENGILOOP_REAL_ROOTFS_TGZ") ?: return
        val c = DefaultManifest.load().components.single { it.id == "rootfs" }
        val file = File(path)
        assertEquals(c.sizeBytes, file.length())
        assertTrue(Sha256.matches(file, c.sha256!!))
        val dest = Files.createTempDirectory("rootfs").toFile()
        file.inputStream().use { TarExtractor(DirectorySink(dest)).extractTarGz(it) }
        assertTrue(File(dest, "usr/bin/bash").canExecute())
        assertTrue(File(dest, "usr/bin/apt-get").canExecute())
        assertTrue(Files.isSymbolicLink(File(dest, "bin").toPath()))
        assertTrue(File(dest, "usr/bin/perl5.38.2").canExecute(), "hard link copied")
        dest.deleteRecursively()
    }

    @Test fun `resume planning`() {
        assertEquals(ResumePlan.Action.Fresh, ResumePlan.plan(0, 100))
        assertEquals(ResumePlan.Action.Resume(40), ResumePlan.plan(40, 100))
        assertEquals(ResumePlan.Action.AlreadyComplete, ResumePlan.plan(100, 100))
        assertEquals(ResumePlan.Action.Fresh, ResumePlan.plan(140, 100))
        val resume = ResumePlan.Action.Resume(40)
        assertTrue(ResumePlan.appendAllowed(resume, 206, "bytes 40-99/100"))
        assertFalse(ResumePlan.appendAllowed(resume, 200, null), "server ignored Range")
        assertFalse(ResumePlan.appendAllowed(resume, 206, "bytes 0-99/100"))
    }

    private fun tar(dir: File, vararg args: String): File {
        val out = File.createTempFile("archive", ".tar.gz")
        val p = ProcessBuilder(listOf("tar", "-czf", out.path, "-C", dir.path) + args).inheritIO().start()
        check(p.waitFor() == 0)
        return out
    }

    @Test fun `extracts files, modes, symlinks and long names with prefix stripping`() {
        val src = Files.createTempDirectory("src").toFile()
        val pkg = File(src, "package/bin").apply { mkdirs() }
        File(pkg, "opencode").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        val longName = "d".repeat(120) + "/file.txt"
        File(src, "package/$longName").apply { parentFile.mkdirs(); writeText("long") }
        try {
            Files.createSymbolicLink(File(src, "package/link").toPath(), File("bin/opencode").toPath())
        } catch (_: java.nio.file.FileSystemException) {
            // Windows host requires Developer Mode or elevation to create symlinks
        }
        File(src, "outside.txt").writeText("skip me")

        val archive = tar(src, "package", "outside.txt")
        val dest = Files.createTempDirectory("dest").toFile()
        archive.inputStream().use { TarExtractor(DirectorySink(dest)).extractTarGz(it, stripPrefix = "package") }

        assertTrue(File(dest, "bin/opencode").canExecute())
        assertEquals("long", File(dest, longName).readText())
        if (File(src, "package/link").exists()) {
            assertEquals("bin/opencode", Files.readSymbolicLink(File(dest, "link").toPath()).toString())
        }
        assertFalse(File(dest, "outside.txt").exists())
    }

    @Test fun `rejects path traversal`() {
        assertFailsWith<IOException> { TarExtractor.normalize("../../etc/passwd") }
        assertEquals("etc/passwd", TarExtractor.normalize("/etc/passwd"))
    }

    /** Optional: point ENGILOOP_REAL_ENGINE_TGZ at the real npm tarball to check the pinned hash and layout. */
    @Test fun `real engine archive matches manifest and extracts`() {
        val path = System.getenv("ENGILOOP_REAL_ENGINE_TGZ") ?: return
        val component = DefaultManifest.load().components.single { it.id == "opencode" }
        val file = File(path)
        assertEquals(component.sizeBytes, file.length())
        assertTrue(Sha256.matches(file, component.sha256!!))
        val dest = Files.createTempDirectory("engine").toFile()
        file.inputStream().use { TarExtractor(DirectorySink(dest)).extractTarGz(it, component.stripPrefix) }
        val bin = File(dest, "bin/opencode")
        assertEquals(component.installedBytes, bin.length())
        assertTrue(bin.canExecute())
        dest.deleteRecursively()
    }
}
