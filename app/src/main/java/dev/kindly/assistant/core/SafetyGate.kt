package dev.kindly.assistant.core

sealed interface Verdict {
    data object Allow : Verdict

    /** Allowed only if the user says yes to [question]. */
    data class Confirm(val question: String) : Verdict

    /**
     * The step would commit money or a booking, so it is never run, whatever the owner would answer.
     * The task ends and the owner is told it is ready and which control to press themselves. [what] is
     * that control, named as the owner will see it, for example "Place order".
     */
    data class HandBack(val what: String) : Verdict

    /** [advice], when present, is the setting the owner can change to permit this; retrying cannot help. */
    data class Deny(val reason: String, val advice: String? = null) : Verdict
}

/**
 * The single place that decides whether a command may run. It trusts nothing the planner says
 * except in the cautious direction: a planner can make a step need confirmation by flagging it
 * risky, but it cannot make the gate skip a check.
 */
object SafetyGate {
    // English only for now; the planner's own "risky" flag covers other languages.
    private val SENSITIVE = Regex(
        "\\b(send|pay|buy|purchase|order|checkout|delete|remove|uninstall|install|transfer|post|publish|share|" +
            "confirm|submit|book|subscribe|sign out|log out|call)\\b",
        RegexOption.IGNORE_CASE,
    )
    // Hindi, in Devanagari, where word boundaries do not apply: send, pay, buy, delete, remove, order, post, share, call.
    private val SENSITIVE_HI = listOf("भेज", "भुगतान", "खरीद", "हटा", "मिटा", "डिलीट", "ऑर्डर", "पोस्ट", "शेयर", "कॉल")
    private val MESSAGE_FIELD = Regex("\\b(message|reply|comment|post|tweet|chat)\\b", RegexOption.IGNORE_CASE)
    private val CAMEL = Regex("([a-z])([A-Z])")

    fun policyFor(pkg: String, policies: List<AppPolicy>): AppPolicy? = policies.firstOrNull { it.pkg == pkg }

    /** Whether this app's screen content may be shown to the planner at all. */
    fun canRead(pkg: String, policies: List<AppPolicy>): Boolean =
        AppRules.risk(pkg) != AppRisk.BLOCKED && policyFor(pkg, policies)?.canRead == true

    /**
     * @param readApps apps whose screens the planner has already been shown in this run. Typing
     *   into any other app asks first, so content read in one app cannot quietly be carried to another.
     */
    fun check(
        command: Command,
        screen: Screen,
        policies: List<AppPolicy>,
        readApps: Set<String> = emptySet(),
        /** Whether the task is an errand (see [Errands]). Only a bare "Book", "Order" or "Confirm" depends on it. */
        errand: Boolean = false,
    ): Verdict = when (command) {
        // Navigation and talking to the user touch no app content.
        // Remembering only writes a note on this phone, which the owner can read and delete.
        // A note lives only for the length of the task, in memory.
        is Command.Done, is Command.AskUser, is Command.Remember, is Command.Lookup, is Command.Note,
        Command.Wait, Command.Back, Command.Home -> Verdict.Allow

        // A phone call always waits for the owner. The loop looks the contact up and words the question.
        is Command.Call -> Verdict.Confirm("Should I call ${command.who}?")

        // Connections have their own check, [checkUse]. One that arrives here by mistake is refused.
        is Command.Use -> Verdict.Deny("that connection could not be checked")

        is Command.OpenApp -> {
            val target = resolveApp(command.app, policies)
            when {
                target == null -> Verdict.Deny("${command.app} is not on your allowed list")
                AppRules.risk(target.pkg) == AppRisk.BLOCKED -> Verdict.Deny("${target.label} is a protected system app")
                else -> Verdict.Allow
            }
        }

        is Command.Scroll -> inApp(screen, policies) { policy ->
            // A slide-to-pay control is finished by swiping it, so a swipe aimed at one, or a sideways swipe
            // on a screen that has one, is the same as pressing it.
            val aimed = command.target?.let { screen.element(it) }?.takeIf { CommitControl.commits(it, screen, errand) }
            val sideways = command.direction == Direction.LEFT || command.direction == Direction.RIGHT
            val slider = aimed ?: if (sideways) CommitControl.sliderOn(screen) else null
            when {
                !policy.canTap -> Verdict.Deny("tapping and scrolling are turned off for ${policy.label}", "Set ${policy.label} to Navigate or Full help in the Apps tab")
                slider != null -> commit(slider, policy)
                else -> Verdict.Allow
            }
        }

        is Command.Tap -> pointer(command.target, command.risky, "tap", screen, policies, errand)
        is Command.LongPress -> pointer(command.target, command.risky, "long-press", screen, policies, errand)

        is Command.TapAt -> inApp(screen, policies) { policy ->
            val under = screen.elementAt(command.x, command.y)
            when {
                !policy.canTap -> Verdict.Deny("tapping and scrolling are turned off for ${policy.label}", "Set ${policy.label} to Navigate or Full help in the Apps tab")
                !seesPictures(policy) -> Verdict.Deny("pictures of the screen are turned off for ${policy.label}", "Turn on \"See the screen as a picture\" for ${policy.label} in the Apps tab")
                under != null && CommitControl.commits(under, screen, errand) -> commit(under, policy)
                else -> decide(
                    // Whatever is known to be under the spot is judged the same way as a numbered item.
                    command.risky || (under != null && (SENSITIVE.containsMatchIn("${under.label} ${words(under.id)}") || SENSITIVE_HI.any { under.label.contains(it) })),
                    policy,
                    if (under != null && under.label.isNotBlank()) "tap \"${under.label.take(60)}\" in ${policy.label}" else "tap that spot in ${policy.label}",
                )
            }
        }

        is Command.Type -> inApp(screen, policies) { policy ->
            val element = screen.element(command.target)
            val carried = readApps.any { it != screen.pkg }
            when {
                !policy.canType -> Verdict.Deny("typing is turned off for ${policy.label}", "Set ${policy.label} to Full help in the Apps tab to allow typing")
                element == null -> Verdict.Deny("there is no item ${command.target} on screen")
                element.password -> Verdict.Deny("password fields are never filled in")
                // Card numbers, expiry dates, CVVs, PINs and one-time codes are the owner's to enter, in any task.
                CommitControl.isPaymentField(element) -> Verdict.Deny("card details, PINs and codes are never typed in for you")
                else -> decide(
                    command.risky || carried,
                    policy,
                    // The whole text: a cut one would leave the rest to be typed unseen.
                    "type \"${command.text}\" in ${policy.label}",
                    if (carried) " It may include something read in another app." else "",
                )
            }
        }

        is Command.PressEnter -> inApp(screen, policies) { policy ->
            if (!policy.canType) {
                Verdict.Deny("typing is turned off for ${policy.label}", "Set ${policy.label} to Full help in the Apps tab to allow typing")
            } else {
                // Enter in a message box sends the message.
                val focused = screen.elements.firstOrNull { it.focused && it.editable }
                val sends = focused != null && MESSAGE_FIELD.containsMatchIn("${focused.text} ${focused.hint} ${words(focused.id)}")
                // Enter in a card, PIN or code field submits the payment.
                if (focused != null && CommitControl.isPaymentField(focused)) {
                    if (policy.blockSensitive) blocked(policy) else Verdict.HandBack("Enter in the payment field")
                } else {
                    decide(command.risky || sends, policy, "press Enter in ${policy.label}, which may send what was typed")
                }
            }
        }
    }

    /** Pictures are never taken of money, security or system apps, whatever the setting says. */
    /**
     * The verdict for using a connection. Off means refused; "look only" refuses anything that
     * changes something; and what is allowed may still wait for the owner's yes.
     */
    fun checkUse(command: Command.Use, reach: Map<String, Reach>, askAlways: Set<String> = emptySet()): Verdict {
        val connection = Catalog.find(command.connection) ?: return Verdict.Deny("there is no connection called \"${command.connection}\"")
        val action = connection.action(command.action) ?: return Verdict.Deny("${connection.label} cannot \"${command.action}\"")
        return when (reach[connection.id] ?: Reach.OFF) {
            Reach.OFF -> Verdict.Deny("no allowed app is set to work through the ${connection.label} connection", "You can choose that for the app in Kindly's Apps tab")
            Reach.LOOK -> if (action.changes) Verdict.Deny("that app is set to look only, so ${connection.label} cannot change anything", "You can raise its level in Kindly's Apps tab") else Verdict.Allow
            Reach.ACT -> if (action.asks || (action.changes && connection.id in askAlways)) Verdict.Confirm("Should I ${action.does}?") else Verdict.Allow
        }
    }

    fun seesPictures(policy: AppPolicy): Boolean = policy.canSee && policy.canRead && AppRules.risk(policy.pkg) == AppRisk.NORMAL

    private fun pointer(target: Int, risky: Boolean, verb: String, screen: Screen, policies: List<AppPolicy>, errand: Boolean): Verdict =
        inApp(screen, policies) { policy ->
            val element = screen.element(target)
            when {
                !policy.canTap -> Verdict.Deny("tapping and scrolling are turned off for ${policy.label}", "Set ${policy.label} to Navigate or Full help in the Apps tab")
                element == null -> Verdict.Deny("there is no item $target on screen")
                CommitControl.commits(element, screen, errand) -> commit(element, policy)
                else -> {
                    // A send button is often just an arrow with no words; its internal name still says "send".
                    val name = element.label.ifBlank { words(element.id) }.take(60)
                    decide(
                        risky || SENSITIVE.containsMatchIn("${element.label} ${words(element.id)}") ||
                            SENSITIVE_HI.any { element.label.contains(it) },
                        policy,
                        "$verb \"$name\" in ${policy.label}",
                    )
                }
            }
        }

    private inline fun inApp(screen: Screen, policies: List<AppPolicy>, then: (AppPolicy) -> Verdict): Verdict {
        // Checked before the list, so a stored policy can never open a protected screen.
        if (AppRules.risk(screen.pkg) == AppRisk.BLOCKED) return Verdict.Deny("this is a protected system screen")
        val policy = policyFor(screen.pkg, policies)
            ?: return Verdict.Deny("the app on screen is not on your allowed list")
        return then(policy)
    }

    /** A control that commits money or a booking: refused where sensitive steps are blocked, otherwise the owner's to press. */
    private fun commit(element: UiElement, policy: AppPolicy): Verdict =
        if (policy.blockSensitive) blocked(policy) else Verdict.HandBack("\"${CommitControl.nameOf(element)}\"")

    private fun blocked(policy: AppPolicy): Verdict = Verdict.Deny("sending, paying and deleting are blocked for ${policy.label}")

    private fun decide(sensitive: Boolean, policy: AppPolicy, what: String, note: String = ""): Verdict = when {
        sensitive && policy.blockSensitive -> blocked(policy)
        sensitive || policy.confirmEveryStep -> Verdict.Confirm("Should I $what?$note")
        else -> Verdict.Allow
    }

    /** "btn_sendMessage" -> "btn send Message", so whole-word matching works on internal names. */
    private fun words(id: String): String = CAMEL.replace(id, "$1 $2").replace('_', ' ')
}
