package ai.engiloop.core.engine

/**
 * Builds proot command lines that run programs inside the on-device Ubuntu userland.
 *
 * Why proot: since Android 10, apps targeting API 29+ may not execve() files they wrote
 * to their own data directory (W^X). proot and its loader are shipped inside the APK as
 * `lib*.so` files in nativeLibraryDir, which is executable. proot intercepts every exec
 * the guest makes (shell, git, ripgrep) and runs it through the loader, which maps the
 * downloaded binary instead of exec'ing it. OpenCode Pocket uses the same Ubuntu + proot
 * arrangement outside Play; it still has to be proven for EngiLoop on physical hardware.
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

    /** Runs [guestArgs] inside the userland with the standard binds. */
    fun guest(guestArgs: List<String>, workdir: String = GUEST_WORKSPACE): List<String> = listOf(
        prootBinary,
        "--kill-on-exit",
        "--link2symlink", // Android app storage forbids hard links; emulate them
        "-0", // fake root inside the guest so package tools behave
        "-r", rootfsDir,
        "-b", "/dev",
        "-b", "/proc",
        "-b", "/sys",
        "-b", "$prootTmpDir:/tmp",
        "-b", "$engineDir:$GUEST_ENGINE_DIR",
        "-b", "$projectsDir:$GUEST_WORKSPACE",
        "-b", "$homeDir:$GUEST_HOME",
        "-w", workdir,
    ) + guestArgs

    /** Starts the official OpenCode server, reachable only from this device. */
    fun command(): List<String> = guest(
        listOf("/usr/bin/env", "-u", "LD_LIBRARY_PATH", "$GUEST_ENGINE_DIR/bin/opencode", "serve", "--hostname", HOST, "--port", port.toString()),
    )

    /** One-time setup of the fresh userland (DNS, apt under proot, git, ripgrep). */
    fun provisionCommand(): List<String> = guest(listOf("/bin/bash", "-c", Provisioning.SCRIPT), workdir = "/")

    fun environment(nameservers: List<String> = emptyList()): Map<String, String> = mapOf(
        "PROOT_LOADER" to prootLoader,
        "PROOT_TMP_DIR" to prootTmpDir,
        "HOME" to GUEST_HOME,
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        "LANG" to "C.UTF-8",
        "TERM" to "xterm-256color",
        "DEBIAN_FRONTEND" to "noninteractive",
        "TMPDIR" to "/tmp",
        "TEMP" to "/tmp",
        "TMP" to "/tmp",
        "ENGILOOP_NAMESERVERS" to nameservers.joinToString(" "),
        // The engine requires this password for every API call (HTTP basic auth, user "opencode").
        "OPENCODE_PASSWORD" to password,
        // Host libproot.so needs nativeLibraryDir in LD_LIBRARY_PATH to find libtalloc.so
        "LD_LIBRARY_PATH" to nativeLibraryDir,
    )

    /** Variables Android sets for the app process that would confuse a glibc guest. */
    fun environmentToRemove(): List<String> = listOf("LD_PRELOAD", "TMPDIR", "TEMP", "TMP")

    val baseUrl get() = "http://$HOST:$port"

    companion object {
        const val HOST = "127.0.0.1"
        const val GUEST_ENGINE_DIR = "/opt/opencode"
        const val GUEST_WORKSPACE = "/workspace"
        const val GUEST_HOME = "/root"
    }
}

object Provisioning {
    /** Present inside the rootfs once [SCRIPT] has finished successfully. */
    const val MARKER = "var/lib/engiloop/provisioned_v2"

    /** Fallback DNS when Android reports none (e.g. a VPN hides them). */
    val FALLBACK_NAMESERVERS = listOf("1.1.1.1", "8.8.8.8")

    /**
     * Android has no /etc/resolv.conf, and apt drops privileges to `_apt`, which fails
     * under proot's fake root. Packages come from Ubuntu's archive and are verified by
     * apt against Ubuntu's signing keys already present in the base image.
     */
    val SCRIPT = """
        set -eu
        unset LD_LIBRARY_PATH 2>/dev/null || true
        export TMPDIR=/tmp
        export TEMP=/tmp
        export TMP=/tmp
        mkdir -p /tmp
        chmod 1777 /tmp
        : > /etc/resolv.conf
        for ns in ${'$'}{ENGILOOP_NAMESERVERS:-1.1.1.1 8.8.8.8}; do echo "nameserver ${'$'}ns" >> /etc/resolv.conf; done
        grep -q localhost /etc/hosts 2>/dev/null || printf '127.0.0.1 localhost\n::1 localhost\n' > /etc/hosts
        echo 'APT::Sandbox::User "root";' > /etc/apt/apt.conf.d/01-engiloop-proot
        echo 'Dpkg::Use-Pty "0";' >> /etc/apt/apt.conf.d/01-engiloop-proot
        dpkg --configure -a || true
        for gid in 9997 20410 50410; do
            grep -q ":${'$'}gid:" /etc/group 2>/dev/null || echo "android_${'$'}gid:x:${'$'}gid:" >> /etc/group
        done
        apt-get update
        apt-get install -y --no-install-recommends ca-certificates git ripgrep openssh-client less
        apt-get install -y --no-install-recommends curl python3 python3-pip python3-venv nodejs npm || true
        mkdir -p /etc
        printf '[global]\nbreak-system-packages = true\n' > /etc/pip.conf 2>/dev/null || true
        grep -q "/usr/local/bin" /root/.bashrc 2>/dev/null || echo 'export PATH="${'$'}PATH:/usr/local/bin:~/.local/bin"' >> /root/.bashrc
        apt-get clean
        mkdir -p /var/lib/engiloop
        date -u +%FT%TZ > /$MARKER
        echo ENGILOOP_PROVISIONED
    """.trimIndent()
}
