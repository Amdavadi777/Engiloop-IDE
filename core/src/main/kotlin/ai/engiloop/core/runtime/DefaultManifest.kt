package ai.engiloop.core.runtime

object DefaultManifest {
    fun load(): RuntimeManifest {
        val text = DefaultManifest::class.java.getResourceAsStream("/ai/engiloop/core/runtime/default-manifest.json")!!
            .bufferedReader().use { it.readText() }
        return RuntimeManifest.parse(text)
    }
}
