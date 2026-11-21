package ai.engiloop.core.runtime

/**
 * Per-component install progress. A component is never reported as usable before
 * [Verified]; the engine as a whole is only "ready" once it answered a health check.
 */
sealed interface ComponentState {
    data object NotInstalled : ComponentState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : ComponentState
    data object Paused : ComponentState
    data object Verifying : ComponentState
    data object Extracting : ComponentState
    /** Hash matched and files are extracted. Not yet proven to run. */
    data class Verified(val version: String) : ComponentState
    data class Failed(val reason: String, val retryable: Boolean) : ComponentState
}

sealed interface EngineState {
    data object NotInstalled : EngineState
    /** First run only: setting up the Ubuntu userland (DNS, git, ripgrep). [lastLine] is real apt output. */
    data class Provisioning(val lastLine: String) : EngineState
    data object Starting : EngineState
    /** The OpenCode server answered GET /api/info. Only this state means "engine works". */
    data class Running(val baseUrl: String, val version: String) : EngineState
    data class Crashed(val exitCode: Int?, val lastLog: String) : EngineState
    data class Unsupported(val reason: String) : EngineState
}
