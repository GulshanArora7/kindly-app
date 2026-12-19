package dev.kindly.assistant.data

import android.content.Context
import dev.kindly.assistant.core.routes.RouteBook
import dev.kindly.assistant.core.routes.RouteStore
import java.io.File
import java.util.concurrent.Executors

/** Saved routes live in one small file in the app's private storage, on this phone only. */
private class RouteFile(private val file: File) : RouteStore {
    private val disk = Executors.newSingleThreadExecutor()

    override fun load(): String? = runCatching { if (file.exists()) file.readText() else null }.getOrNull()

    override fun save(text: String) {
        disk.execute { runCatching { file.writeText(text) } }
    }
}

/** The one set of saved routes, shared by the service (which learns and replays) and the settings page (which lists and deletes). */
object SavedRoutes {
    private var kept: RouteBook? = null

    val book: RouteBook get() = checkNotNull(kept) { "SavedRoutes.init has not been called" }

    @Synchronized
    fun init(context: Context) {
        if (kept != null) return
        val app = context.applicationContext
        val settings = Settings(app)
        kept = RouteBook(RouteFile(File(app.filesDir, "routes.json")), enabled = { settings.savedRoutes })
    }
}
