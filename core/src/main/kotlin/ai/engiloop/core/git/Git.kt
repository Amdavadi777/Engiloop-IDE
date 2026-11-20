package ai.engiloop.core.git

import kotlinx.serialization.Serializable

/** OpenCode `Vcs.Info`. */
@Serializable
data class VcsInfo(val provider: String? = null, val branch: VcsBranch = VcsBranch())

@Serializable
data class VcsBranch(val current: String? = null, val default: String? = null)

/** OpenCode `Vcs.FileStatus`. */
@Serializable
data class VcsFileStatus(val file: String, val additions: Int = 0, val deletions: Int = 0, val status: String = "modified")

/**
 * Git commands EngiLoop runs inside the userland. Arguments are passed as an argv list
 * (no shell), and user input is validated first so it can never be read as an option.
 */
object GitCommands {
    fun inRepo(dir: String, vararg args: String) = listOf("/usr/bin/git", "-C", dir) + args

    fun stageAll(dir: String) = inRepo(dir, "add", "-A")
    fun commit(dir: String, message: String): List<String> {
        require(message.isNotBlank()) { "Write a commit message." }
        return inRepo(dir, "commit", "-m", message.trim())
    }
    fun createBranch(dir: String, name: String): List<String> {
        require(validBranch(name)) { "That is not a valid branch name." }
        return inRepo(dir, "switch", "-c", name)
    }
    fun switchBranch(dir: String, name: String): List<String> {
        require(validBranch(name)) { "That is not a valid branch name." }
        return inRepo(dir, "switch", name)
    }
    fun pull(dir: String) = inRepo(dir, "pull", "--ff-only")
    fun push(dir: String, branch: String): List<String> {
        require(validBranch(branch)) { "That is not a valid branch name." }
        return inRepo(dir, "push", "-u", "origin", branch)
    }
    fun log(dir: String, count: Int = 20) = inRepo(dir, "log", "--oneline", "-n", count.coerceIn(1, 200).toString())
    fun setIdentity(name: String, email: String): List<List<String>> {
        require(name.isNotBlank() && !name.contains('\n')) { "Enter your name." }
        require(EMAIL.matches(email.trim())) { "Enter a valid email." }
        return listOf(
            listOf("/usr/bin/git", "config", "--global", "user.name", name.trim()),
            listOf("/usr/bin/git", "config", "--global", "user.email", email.trim()),
        )
    }
    fun identity() = listOf("/usr/bin/git", "config", "--global", "--get", "user.email")

    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    /** A practical subset of `git check-ref-format --branch`. */
    fun validBranch(name: String): Boolean {
        if (name.isEmpty() || name.length > 200) return false
        if (name.startsWith("-") || name.startsWith("/") || name.endsWith("/") || name.endsWith(".") || name.endsWith(".lock")) return false
        if (name.contains("..") || name.contains("//") || name.contains("@{") || name == "@") return false
        if (name.split('/').any { it.startsWith(".") }) return false
        return name.none { it.isWhitespace() || it.code < 32 || it.code == 127 || it in "~^:?*[\\" }
    }

    /** Short, human summary of git's output for a failed command. */
    fun explain(output: String): String = when {
        "Authentication failed" in output || "could not read Username" in output ->
            "The remote needs a sign-in. Set up a credential (for example a personal access token) in the terminal with git, then try again."
        "Please tell me who you are" in output -> "Set your name and email for commits first."
        "not a git repository" in output -> "This project is not a git repository yet."
        "Not possible to fast-forward" in output || "diverged" in output ->
            "Your branch and the remote have diverged. Resolve it in the terminal (pull with rebase or merge)."
        "nothing to commit" in output -> "There is nothing to commit."
        else -> output.lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n")
    }
}
