package ai.engiloop.core.runtime

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Sha256 {
    fun of(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun of(file: File): String = file.inputStream().use(::of)

    fun matches(file: File, expected: String): Boolean = of(file).equals(expected, ignoreCase = true)
}
