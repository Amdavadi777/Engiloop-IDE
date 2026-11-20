package ai.engiloop.core.runtime

/**
 * Decides how to continue a download from a `.part` file (spec 5: resumable downloads).
 */
object ResumePlan {
    sealed interface Action {
        /** Send no Range header and write from scratch. */
        data object Fresh : Action
        /** Send `Range: bytes=<from>-` and append. */
        data class Resume(val from: Long) : Action
        /** The partial file is already complete; go straight to verification. */
        data object AlreadyComplete : Action
    }

    fun plan(partialBytes: Long, expectedSize: Long): Action = when {
        partialBytes <= 0 -> Action.Fresh
        partialBytes == expectedSize -> Action.AlreadyComplete
        partialBytes > expectedSize -> Action.Fresh // corrupt or a different artifact: start over
        else -> Action.Resume(partialBytes)
    }

    /**
     * After the request: a server that ignored the Range header answers 200 with the
     * whole body, so the partial file must be truncated instead of appended to.
     */
    fun appendAllowed(action: Action, httpStatus: Int, contentRange: String?): Boolean {
        if (action !is Action.Resume) return false
        if (httpStatus != 206 || contentRange == null) return false
        val start = Regex("""^bytes (\d+)-""").find(contentRange)?.groupValues?.get(1)?.toLongOrNull()
        return start == action.from
    }
}
