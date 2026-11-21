package ai.engiloop.core.chat

/**
 * Spec 8 modes. OpenCode ships `build` and `plan`; Ask, Debug and Review are added as
 * ordinary OpenCode agent files (Markdown with front matter) in the engine's global
 * config folder, so the engine itself enforces their permissions.
 */
object DefaultAgents {
    /** Guest path relative to the home folder. */
    const val DIR = ".config/opencode/agent"

    val files: Map<String, String> = mapOf(
        "ask.md" to """
            ---
            description: Answers questions about the project without changing files
            mode: primary
            permission:
              edit: deny
              bash: ask
            ---
            You are in Ask mode. Explain and answer questions about the code. Read files as needed.
            Do not modify files unless the user explicitly asks you to switch to Build mode.
        """.trimIndent(),
        "debug.md" to """
            ---
            description: Investigates errors, finds the root cause and fixes it
            mode: primary
            permission:
              bash: ask
            ---
            You are in Debug mode. Reproduce the problem first, find the root cause from evidence
            (logs, tests, code), make the smallest fix, and run the relevant check again to confirm.
        """.trimIndent(),
        "review.md" to """
            ---
            description: Reviews code quality, security and architecture without editing
            mode: primary
            permission:
              edit: deny
              bash: ask
            ---
            You are in Review mode. Review the requested code for correctness, security and
            architecture. Report concrete findings with file and line. Do not modify files.
        """.trimIndent(),
    )

    /** Display order and labels for the mode picker; ids are OpenCode agent ids. */
    val modes = listOf("ask" to "Ask", "plan" to "Plan", "build" to "Build", "debug" to "Debug", "review" to "Review")
}
