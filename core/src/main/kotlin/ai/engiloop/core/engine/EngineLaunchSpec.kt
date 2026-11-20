package ai.engiloop.core.engine

/**
 * Builds the command line that starts the official OpenCode server inside an isolated
 * Linux userland on Android.
 *
 * Why proot: since Android 10, apps targeting API 29+ may not execve() files they wrote
 * to their own data directory (W^X). proot and its loader are shipped inside the APK as
 * `lib*.so` files in nativeLibraryDir, which is executable. proot intercepts every exec
 * the engine makes (shell, git, ripgrep) and runs it through the loader, which maps the
 * downloaded binary instead of exec'ing it. This is the approach the Termux Play build
 * and other Play-distributed Linux environments rely on, but it still has to be proven
 * on physical hardware for this engine (see docs/PHASE0_FINDINGS.md).
 */
data class EngineLaunchSpec(
    val nativeLibraryDir: String,
    val rootfsDir: String,
    val engineDir: String,
    val projectsDir: String,
    val homeDir: String,
    val prootTmpDir: String,
    val port: Int,
    val password: String,
) {
    val prootBinary get() = "$nativeLibraryDir/libproot.so"
    val prootLoader get() = "$nativeLibraryDir/libproot-loader.so"

    fun command(): List<String> = listOf(
        prootBinary,
        "--kill-on-exit",
        "--link2symlink", // Android app storage forbids hard links; emulate them
        "-0", // fake root inside the guest so package tools behave
        "-r", rootfsDir,
        "-b", "/dev",
        "-b", "/proc",
        "-b", "/sys",
        "-b", "$engineDir:$GUEST_ENGINE_DIR",
        "-b", "$projectsDir:$GUEST_WORKSPACE",
        "-b", "$homeDir:$GUEST_HOME",
        "-w", GUEST_WORKSPACE,
        "$GUEST_ENGINE_DIR/bin/opencode",
        "serve",
        "--hostname", HOST,
        "--port", port.toString(),
    )

    fun environment(): Map<String, String> = mapOf(
        "PROOT_LOADER" to prootLoader,
        "PROOT_TMP_DIR" to prootTmpDir,
        "HOME" to GUEST_HOME,
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        "LANG" to "C.UTF-8",
        "TERM" to "xterm-256color",
        // The engine requires this password for every API call (HTTP basic auth, user "opencode").
        "OPENCODE_PASSWORD" to password,
    )

    /** Removes variables Android sets for the app process that would confuse a glibc/musl guest. */
    fun environmentToRemove(): List<String> = listOf("LD_PRELOAD", "LD_LIBRARY_PATH")

    val baseUrl get() = "http://$HOST:$port"

    companion object {
        const val HOST = "127.0.0.1"
        const val GUEST_ENGINE_DIR = "/opt/opencode"
        const val GUEST_WORKSPACE = "/workspace"
        const val GUEST_HOME = "/root"
    }
}
