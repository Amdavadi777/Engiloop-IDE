package ai.engiloop.app.ui

import ai.engiloop.app.container
import ai.engiloop.app.ui.onboarding.CompatibilityScreen
import ai.engiloop.app.ui.onboarding.RuntimeSetupScreen
import ai.engiloop.app.ui.onboarding.WelcomeScreen
import ai.engiloop.app.ui.workspace.WorkspaceShell
import ai.engiloop.core.compat.CompatibilityReport
import ai.engiloop.core.compat.PerformanceMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

private enum class Step { WELCOME, COMPATIBILITY, RUNTIME }

/** First-launch flow (spec 5): welcome, compatibility, runtime install, then the workspace. */
@Composable
fun AppRoot(windowSize: WindowSizeClass) {
    val container = LocalContext.current.container
    val onboarded by container.preferences.onboardingComplete.collectAsState(initial = null)
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    var report by remember { mutableStateOf<CompatibilityReport?>(null) }
    val scope = rememberCoroutineScope()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (onboarded) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            true -> WorkspaceShell(windowSize)
            false -> when (step) {
                Step.WELCOME -> WelcomeScreen(onContinue = { step = Step.COMPATIBILITY })
                Step.COMPATIBILITY -> CompatibilityScreen(onReport = { report = it }, onContinue = { step = Step.RUNTIME })
                Step.RUNTIME -> RuntimeSetupScreen(onFinish = {
                    scope.launch { container.preferences.completeOnboarding(report?.recommendedMode ?: PerformanceMode.LITE) }
                })
            }
        }
    }
}
