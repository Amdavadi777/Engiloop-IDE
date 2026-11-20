package ai.engiloop.app

import ai.engiloop.app.data.AppPreferences
import ai.engiloop.app.data.EngiLoopDatabase
import ai.engiloop.app.data.ProjectRepository
import ai.engiloop.app.engine.EngineController
import ai.engiloop.app.runtime.RuntimeInstaller
import ai.engiloop.app.runtime.RuntimePaths
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

class EngiLoopApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Hand-rolled dependency container; a DI framework is not worth its cost at this size. */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val paths = RuntimePaths(app)
    val preferences = AppPreferences(app)
    val installer = RuntimeInstaller(app, paths)
    val engine = EngineController(app, paths, scope)
    val database = EngiLoopDatabase.create(app)
    val projects = ProjectRepository(app, paths, database.projects(), engine)
    val account = ai.engiloop.app.account.AccountRepository(app, scope)
    val billing = ai.engiloop.app.billing.BillingRepository(app, account, scope).also { it.start() }
}

val android.content.Context.container: AppContainer
    get() = (applicationContext as EngiLoopApplication).container
