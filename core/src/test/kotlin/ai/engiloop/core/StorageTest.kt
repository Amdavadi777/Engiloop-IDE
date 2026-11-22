package ai.engiloop.core

import ai.engiloop.core.runtime.DefaultManifest
import ai.engiloop.core.storage.DiskUsage
import ai.engiloop.core.storage.StoragePlan
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorageTest {
    @Test fun `disk usage counts files once and ignores symlinks`() {
        val root = Files.createTempDirectory("usage").toFile()
        File(root, "a/b").mkdirs()
        File(root, "a/b/f1").writeBytes(ByteArray(1000))
        File(root, "f2").writeBytes(ByteArray(500))
        try {
            Files.createSymbolicLink(File(root, "loop").toPath(), root.toPath())
            Files.createSymbolicLink(File(root, "abs").toPath(), File("/usr").toPath())
        } catch (_: java.nio.file.FileSystemException) {
            // Windows host requires Developer Mode or elevation to create symlinks
        }
        assertEquals(1500, DiskUsage.of(root))
        assertEquals(0, DiskUsage.of(File(root, "missing")))
    }

    @Test fun `storage plan needs download plus unpacked size`() {
        val all = DefaultManifest.load().components
        val need = StoragePlan.requiredBytes(all)
        assertTrue(need > all.sumOf { it.sizeBytes + it.installedBytes })
        assertFalse(StoragePlan.hasRoom(all, 300L * 1024 * 1024))
        assertTrue(StoragePlan.hasRoom(emptyList(), 0))
    }
}
