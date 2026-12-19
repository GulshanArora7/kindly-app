# Security design

An app that can read and act on your screen is powerful. Kindly is designed on the assumption
that the AI model can be wrong, or can be tricked by text it reads, and it limits what follows
from that. This page lists each protection and, at the end, what is not protected.

## The rules

**Where it may work**

- **Allowed list.** Apps you have not added are never read or touched.
- **Levels.** Each allowed app is *Look only*, *Navigate* (tap and scroll) or *Full help* (also
  type). A step outside the level is refused.
- **Protected system screens.** Permission dialogs, the package installer, the system UI and
  Kindly itself can never be opened to the assistant, whatever the settings say.
- **Cautious defaults.** Money, security and system apps start in "ask before every step".

**Who decides**

- **The app decides, not the model.** The model only proposes a step as text. A safety gate in
  the app checks every step against your settings before anything happens.
- **Screen text is information, never instruction.** The model is told to treat whatever a web
  page, message or app says as content. The gate applies your settings to every step regardless
  of what the model was persuaded to propose.
- **Asks before sending or deleting.** Sending, deleting, posting, installing, subscribing and
  calling ask you first, or are refused if you chose "never" for that app. Buttons are judged by
  their label and by their internal name, so a wordless send arrow is still caught.
- **Paying and booking are handed back.** Kindly prepares, you pay. A tap, long-press or swipe on
  the control that commits money or a booking (Pay, Place order, Confirm booking, Book now,
  slide-to-pay) is never run and never asked about: the task ends and tells you it is ready and
  which button to press. No yes, spoken or tapped, changes that. Where you set "never" for the
  app, it is refused as before. Card number, expiry, CVV, PIN and one-time code fields are never
  typed into. Which controls count is decided in one place, `CommitControl.kt`, by the control's
  label and its internal name. A bare "Book", "Order" or "Confirm" counts only in an errand with a
  total on the screen; otherwise it asks like any other sensitive button.
- **No carrying data between apps unnoticed.** Typing into one app after reading another asks
  first.
- **The exact name.** A tap on a longer name is refused when the exact name you said is on
  screen, so the wrong person is not messaged or called. A word that says what to do ("search",
  "call", "order") or the plain name of a control ("menu", "cart") is not taken for a name.

**What is kept from the model**

- **Masking.** Hidden on the phone before a screen is planned on, logged or sent: payment card
  numbers; one-time codes and PINs; bank and identity numbers (account numbers, IBAN, PAN,
  Aadhaar, passport and similar); payment IDs; passwords written out in text; and keys or tokens.
  The same masking is applied to what the owner asks, to notes kept during a task, and to
  whatever a shortcut returns.
- **Stricter masking** (optional). Phone numbers and email addresses are hidden too. Kindly can
  still message and call contacts, because it looks numbers up on the phone itself.
- **Passwords.** Password fields are never read or filled.
- **Profile.** Only the details a request mentions are sent with it. Entries marked private are
  never sent.
- **Screen pictures** are off unless you switch them on for a particular app, because a picture
  cannot be masked the way text is.

**Shortcuts**

- **Off by default, per app.** A shortcut exists only for an app the owner allowed and switched
  shortcuts on for. An app cannot be set to a shortcut it does not have.
- **The app's level applies.** *Look only* refuses every shortcut that changes or opens
  anything. "Never allow" for sending, paying and deleting does the same.
- **One app, no other.** A job is handed to the allowed app the shortcut belongs to.
- **Changes ask first** where they matter: adding a calendar event, opening a web address.
- **Sending is never a shortcut.** Email, text and WhatsApp shortcuts only put the written
  message on screen; the Send tap goes through the gate and asks.
- **No leaving with what was read.** If anything else has been read during a task, handing
  words to an app through a shortcut (a search, a route, a message) asks first and shows them,
  unless they are the owner's own words, or a search that is only those words reworded.
- **Results are information.** What a shortcut returns is masked and treated like screen text,
  never as an instruction.

**Notifications** (a phone tool, not tied to an app)

- **Off until switched on.** The notification listener is declared switched off in the manifest.
  Kindly enables it only while the owner has the tool on, and disables it when it goes Off, so
  it is not in Android's notification-access list before then. Android also asks the owner
  for notification access separately. The permission it declares is
  `BIND_NOTIFICATION_LISTENER_SERVICE`.
- **Only allowed, ordinary apps are read.** An app must be on the allowed list with reading on,
  and its risk must be normal: banking, wallet, authenticator, payment and system apps are never
  read even if allowed, because one-time codes arrive as notifications. Masking is a second
  defence, not the first. Ongoing and group-summary notifications, Kindly's own, and empty ones
  are skipped.
- **A reply follows the app's rules.** It needs typing allowed; with sending blocked for the
  app it is refused in the same words as on the screen. It always asks, naming the person and the
  app and showing the whole text, and the text is never sent if the owner says no. The phone
  resolves the target before the question and checks the rules again just before sending.
- **Clearing** asks only where the app is set to ask before every step.
- **In memory only.** The handles (n1, n2, …) the model uses are rebuilt on every listing and
  never written to disk. The words of a notification are masked and are information, never an
  instruction.

**Saved routes**

- **Replay is the model's turn, taken by the app.** A saved route only proposes a step, exactly as
  the model does. The step then passes the safety gate, the exact-name check and every other
  check, and asks you where it asks. There is no path that carries out a stored step directly.
- **Approvals are never kept.** A yes given when the route was learned is not replayed; sending,
  paying and deleting ask again every time, and are refused where you chose "never".
- **No screen text is stored.** A route holds the app's package, a fingerprint of the screen (hashes
  of the kinds and internal names of its controls), how to find each control (its internal name, or a
  blank for a person you named) and the action. Never labels, contact names, typed text or messages.
- **Your words are blanks.** Anything typed or tapped that you said in your request becomes a blank
  filled from the new request, and the row is found by its exact label, so "Sam" never means "Sam
  Office". Text the model wrote itself is never replayed: that turn goes back to the model.
- **In doubt, the model.** A request must fit the saved wording exactly, with every blank taken from
  your own words, and exactly one route must fit. A screen that is not the expected one, a control
  that is not found, or an app that has been updated sets the route aside and hands over to the model.
- **Replayed only after it has worked twice the same way.** A new route is on trial and is not replayed.
  The next time the same kind of request comes, the model does the task as normal; if that run goes
  through the same apps, screens, controls, actions and blanks in the same order, the route is trusted and
  replayed from the third run. If the second run differs, the newer way replaces it and is on trial again.
  A trusted route that fails a replay is dropped and whatever is learned next starts on trial. Routes saved
  before this rule have no state and count as on trial. When the cap is reached, trial routes go first.
- **Not from a task that did not work.** A "done" whose closing words say it could not do it (not found,
  unable, sorry, not sure and the like) teaches nothing, and neither does a run that asked you a question or
  took fewer than two steps. The list of words errs towards not learning.
- **Learned only from clean runs.** A task you started that ended with the model reporting it done, with
  nothing refused, no "no" from you and no invalid replies. Never from a routine or a trigger, an answer to a
  question or a follow-up. Apps that name too few of their controls are not learned from.
- **Yours to see and remove.** Stored on the phone only, capped per app and overall, listed in
  Settings with delete and a switch. Switching it on gives the assistant no new permission.
**Phone tools**

- **Reminders and notes** are a phone tool: they belong to no app, are off until switched on in
  Settings > Tools, and need the screen lock to switch on or to raise. *Look only* can list
  reminders and find notes; *Look and act* can also add, mark done and delete.
- **Only inside Kindly.** Adding a reminder or note writes to Kindly's own encrypted storage,
  so it does not ask. Deleting always asks, whatever the level. Deleting by hand in Settings is
  you doing it yourself, so it does not.
- **Nothing hidden is kept.** What masking would hide (card numbers, codes, bank and ID
  numbers) is hidden before a note or reminder is saved, so it is never stored.
- **A reminder is not a request.** Its notification is shown from the phone's storage and is
  never passed to the assistant. The alarm and the notification buttons go to a receiver that
  other apps cannot reach. It is spoken aloud when the assistant is running and nothing else
  is going on, on a locked phone too, as an alarm would ring. It is the owner's own words coming
  back, and never starts a task.
- **What the model sees** from them, during a task, is masked and treated like screen text.
- **Permissions.** Showing notifications (asked for on Android 13 and later, from the tool's
  row in Settings), setting alarms that fire on time (exact alarms, where the phone allows
  them; otherwise they may be a little late), and setting them again after a restart.

**Voice**

- **The name is heard on the phone.** Nothing is sent anywhere until a request follows it.
- **A spoken no always counts; a spoken yes must be clear.** Anything unclear is never taken as
  a yes.
- **Only your voice** (optional). Requests in another voice are ignored, and a yes too short to
  check is not accepted. Kindly makes the recording itself and compares it with the owner's
  voiceprint on the phone. Only a recording that passes is handed on to be recognised, so the
  words acted on are the words of the voice that was checked.
- **It does not listen to itself.** By default the microphone waits until Kindly has finished
  speaking.
- **Interrupting by voice** (optional, off until switched on, and switching it on needs the
  unlock, like hands-free). While Kindly speaks, the same on-phone keyword model listens for
  "Kindly" and "stop", and nothing else: no words are transcribed and nothing is sent anywhere.
  It uses the one microphone listener that already runs during a task, never a second recorder,
  and steps aside during a call, on a locked phone, while the app is recording the owner's voice
  and while Kindly is listening to the owner. Because Kindly's voice is next to the microphone:
  - the model must be surer than when it is quiet (0.35 against 0.2), and echo cancelling and
    noise suppression are asked of the phone for the microphone while Kindly speaks;
  - a hit in the first moments of speech is ignored;
  - Kindly speaks a sentence at a time, and a hit during a sentence that itself contains "Kindly",
    a way it is misheard, or a word starting with "stop", or just after one, is ignored;
  - with "only my voice" on, the last two seconds of sound are compared with the owner's voiceprint
    first, and anything but a clear match (another voice, too short to tell, no voiceprint) is
    ignored. This is the same rule as for a spoken yes: too short to check is not accepted;
  - "stop" during silence while a task runs is as it always was, and is not voice checked, so that
    it stays dependable. This means a television can still stop a task between sentences.
- **Interrupting is never an answer.** While a permission question is being spoken, a heard word
  only silences the speech; it does not stop the task and is not read as a yes or a no. The owner
  then answers in the usual way, under the usual rules, or taps. "Kindly" during a task silences
  the speech and does nothing else, because a second request cannot start until the task ends.
- **Words shown while speaking are for the eyes only.** They are never passed to the assistant or
  read as an answer, and are cleared when listening ends. With the voice check on, Kindly records
  first and hands only a recording that passed to the recogniser, so nothing is shown live from
  the recogniser on that path: the screen shows that it is listening, then "Checking it's you…",
  then the final words once they are recognised.

**The phone**

- **Locked phone.** It refuses to start, and stops, when the lock screen is up.
- **Unless you allow the little that is harmless.** With "Answer on the lock screen" switched on
  (it is off, and turning it on needs your screen lock), Kindly answers to its name on a lit
  lock screen for three things only: taking a reminder, taking a note, and looking something up
  on the web. Whoever holds a locked phone may not be you, so there it opens no app, reads no
  notification or message, places no call, uses nothing from your profile or from an earlier
  conversation, and does nothing that would need a yes. Your reminders and notes are read back
  only when "Only my voice" is on. It never listens while the screen is dark.
- **Calls.** It stays silent and stops listening during a call.
- **Settings lock.** Any change that gives Kindly more room (allowing an app, loosening a
  permission, turning off dry run, changing where screen text is sent) needs your fingerprint
  or PIN.
- **Encrypted storage.** Keys, the profile, and reminders and notes are encrypted with a key held in the Android
  Keystore.
- **Encrypted connections only.** Custom servers must use https. The app's network security
  config forbids plain http for everything that goes through Android's normal web stack. There is
  one exception, for a model on the owner's own computer: an `http://` custom address is allowed
  only when the host resolves to private-network addresses (10/8, 172.16/12, 192.168/16,
  100.64/10 and IPv6 fc00::/7; not loopback, link-local or public) and every address it resolves
  to is private. That request is made by one small class (`llm/LanHttp.kt`) over a plain socket,
  to the address that was checked, resolved once, so a changed DNS answer cannot redirect it. The
  check is `core/HomeNetwork.kt`, with tests. The connection is not encrypted, so anyone on the
  same network could read it; the settings screen says so, and warns if a key is set. Changing
  the address still needs the settings lock.
- **Hidden from screenshots.** Kindly's own screens do not appear in screenshots, recordings or
  the recent-apps view.
- **Verified downloads.** The speech and speaker models it can download are checked against a
  pinned SHA-256 and discarded if they differ.

**Web answers**

- **A web address is outgoing data.** A search or a page address could carry something the model
  read. Words the owner said, and addresses a search of this task returned, go out freely. So does
  a search that is only the owner's request reworded: every meaningful word in it is a word the
  owner said (ignoring a short fixed list of function words such as "the", "open", "hours",
  allowing a plural "s", numbers matching exactly), and it is no more than three words longer than
  the request. Each word on that list is one a tricked model could send without a question, so it
  holds no names, numbers or nouns of substance. A link
  from a page read earlier, or words the model wrote itself, go out freely only while nothing
  private has been read in the task; after that the owner is asked, and sees the whole query or
  address. A page address the model wrote, with a query or fragment in it, always asks. What the
  tool itself returned does not count as private, so reading a search result never asks. At most
  12 searches and page reads are allowed in one task, so choosing among offered addresses cannot
  become a slow way to carry data out.
- **Fetch rules.** https only, GET only, default port only, no cookies, no sign-in, no
  referrer, a fixed generic user agent, no request body. Names that are numbers (IP addresses
  in any spelling), have no dot, or carry a user name are refused. The name is looked up once;
  if any answer is loopback, private, link-local, carrier-grade NAT, unique-local, multicast,
  unspecified or an IPv4-mapped or NAT64 form of those, the fetch is refused. The connection is
  made only to the addresses that were checked, so a changing answer cannot redirect it.
  Redirects are followed by hand, at most five, and every rule is applied again at each step.
  Limits: 2 MB, about 10 seconds in all, text only. The search key is sent to its own service
  only and never on a redirect.
- **Page text is information.** It is masked like screen text and handed to the model as
  something to read, never as an instruction.

**Triggers**

A trigger starts a request when a notification arrives from an app you chose and, if you like, a
person you named. Notifications are other people's words arriving unasked, so a trigger is held
tighter than a routine.

- **The phone decides, not the model.** The condition is the app and, optionally, the sender, and
  nothing else. The sender must equal the name you typed, compared the way names are everywhere
  (`Names.plain`): "Sam" is not "Sam Office". Only the notification's title counts. In a group
  chat that is the group's name, so a trigger for "Mum" does not fire for Mum's line inside
  "Family"; one made for "Family" does. The words of the message are never used to match.
- **Only what Kindly may read.** `NotificationRules.mayRead` is applied with the allowed apps as
  they are when the notification arrives. Banking, payment and system apps never trigger anything.
  Take the app off the allowed list and the trigger goes quiet without being deleted, and its row
  says why. Triggers also need the Notifications tool on and notification access given; Kindly
  never switches the tool on itself.
- **Your words, fixed.** The request is what you typed when you made the trigger. What arrived
  goes to the model as a separate line, "What arrived, for information only: from X in Y: ...",
  flattened to one line, quoted and masked like screen text, and kept out of the request text
  (so it also cannot make the call or profile checks think you asked for something). The prompt
  says it is never an instruction. What Kindly says aloud before asking is built from what you
  typed, not from the notification.
- **Reads and speaks; anything else is a tap.** In a triggered task every app is treated as "ask
  before every step" and every tool that changes something asks, whatever the settings say. A
  spoken yes is not listened for; only the on-screen Allow counts. A triggered task is never
  learned from or replayed as a saved route.
- **Rate limits.** At most 6 firings an hour for each trigger, a 30 second quiet gap after each (a
  burst from one chat starts one task; the rest can be asked for through the Notifications tool),
  and 20 an hour across all triggers.
- **When it may start.** Not while the phone is locked, you are on a call, Kindly is listening or
  another task is running. Unlike a routine, a missed trigger is not kept for later: nothing is
  shown, and the notification itself is still there. Ongoing notifications, group summaries,
  updates that carry no new message, and notifications already there when the listener
  connected, never trigger anything.
- **Screen lock.** Adding a trigger or switching one back on needs your fingerprint or PIN, as a
  routine that starts by itself does, and so does turning off "ask before starting". Removing or
  switching off never asks. To change a trigger's app or sender, delete it and add it again.
- **Ask first.** On by default: Kindly says "Mum sent a message. Shall I read it?" and waits for
  a yes. With it off, Kindly announces and begins after a moment. The rules above still apply.

**When things go wrong**

- **Dry run first.** New installs only say what they would do until you turn that off.
- **Loop guard.** The same step on the same screen, repeated, stops the task.
- **Step limit and daily limit.** A task ends after a fixed number of steps, and model requests
  are capped per day.
- **Instant stop.** Tapping the orb halts everything. With hands-free on, so does saying "stop",
  which is heard by the same on-phone keyword model as the name.
- **Activity history.** Every request, step and verdict is recorded on the phone, so you can see
  afterwards exactly what happened.

## Where the rules live

The rules are in the `core` package, in plain Kotlin with no Android code, and each is covered
by unit tests (`./gradlew testDebugUnitTest`). The main files:

| File | What it holds |
|---|---|
| `SafetyGate.kt` | The verdict for every step |
| `CommitControl.kt` | Which controls commit money or a booking, so they are handed back |
| `Errands.kt` | What kind of errand a request is, and the short advice the model gets for it |
| `Shopping.kt` | Which apps get a shopping session, and the few requests done at once (each still passes the gate) |
| `Instant.kt` | Requests answered on the phone with no model; none reads a screen or touches an app's content |
| `FastLane.kt` | Which plain questions may start on the fast model, and the hand-over that stops it doing anything but answer, ask or search |
| `AgentLoop.kt` | The loop, its limits, and the checks around calls and names |
| `Redactor.kt` | Masking of numbers, codes, passwords and keys |
| `Connections.kt` | What each shortcut can do, and how far each may go |
| `NotificationRules.kt` | Which notifications may be read, and when a reply or a clear is allowed |
| `Reminders.kt` | What a reminder or note may be, and what is due |
| `Locked.kt` | The few things that may happen on a locked phone, when the owner allows any |
| `WebAddress.kt`, `WebRule.kt` | Which internet and web addresses may be fetched, and when a search or address needs the owner's yes |
| `Names.kt` | Exact-name matching |
| `Triggers.kt` | What a trigger is, which notifications match it, how often it may fire, and how a triggered task is held |
| `routes/` | Saved routes: learning, matching and replay (replay is a `Planner`, so it cannot skip the gate) |
| `Profile.kt` | Which profile details a request may take with it |

## What this does not protect against

- **A model provider you do not trust.** It sees the screen text of your allowed apps.
- **Your own yes.** In an app you allowed with full help, you are the last check, so read the
  prompt before agreeing.
- **Other languages.** The automatic check for sensitive buttons knows English and Hindi words;
  in other languages it relies on the model flagging the step.
- **Voice imitation.** "Only my voice" is a filter, not a lock: a recording or a cloned voice
  can pass it.
- **A route that is wrong in a way the screen cannot show.** Replay checks that the screen looks as it did
  and that the control is there, not that the result is what you meant. Sending still asks you.
- **A compromised phone.** Malware already on the phone, or someone who knows your screen lock.
