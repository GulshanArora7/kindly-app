package dev.kindly.assistant.device.connections

import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.web.WebAnswers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Web answers: a search, or the text of a page, without opening the browser. It belongs to no
 * app, so the owner switches it on in Settings, Tools. The network work is done off the main
 * thread, and every request goes through the one safe fetch in the web package.
 */
internal object AnswersConnection : SuspendingPhoneConnection {
    override val info = Catalog.ANSWERS

    /** A tool, not an app's shortcut: no installed app is ever offered it. */
    override fun offeredBy(phone: Phone, pkg: String) = false

    override suspend fun runSuspending(phone: Phone, action: String, args: Map<String, String>, app: String): String {
        val answers = phone.answers()
        return runInterruptible(Dispatchers.IO) {
            when (action) {
                "search" -> answers.search(args["query"])
                "read" -> answers.read(args["url"], args["from"])
                else -> "failed: there is no such action"
            }
        }
    }
}
