<h1 align="center">Kindly</h1>

<p align="center">
  <b>An Android assistant that operates your phone for you,<br>
  only inside the apps you allow.</b>
</p>

<p align="center">
  <a href="https://github.com/GulshanArora7/kindly-app/actions/workflows/build.yml"><img alt="Build" src="https://github.com/GulshanArora7/kindly-app/actions/workflows/build.yml/badge.svg"></a>
  <img alt="Licence: AGPL-3.0" src="https://img.shields.io/badge/licence-AGPL--3.0-blue">
  <img alt="Android 9+" src="https://img.shields.io/badge/Android-9%2B-3ddc84">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.0-7f52ff">
</p>

<p align="center">
  <img src="docs/screenshots/home.jpg" width="19%" alt="The Assistant tab, with the orb">
  <img src="docs/screenshots/session.jpg" width="19%" alt="The session, with Kindly working on a request">
  <img src="docs/screenshots/light.jpg" width="19%" alt="The same session in the light theme">
  <img src="docs/screenshots/shortcuts.jpg" width="19%" alt="An app's card: screen only, or screen plus shortcuts">
  <img src="docs/screenshots/activity.jpg" width="19%" alt="Activity history">
</p>

<p align="center"><sub>Assistant · Session · Light theme · Per-app permissions and shortcuts · Activity</sub></p>

<p align="center">
  <a href="docs/user-guide.md"><b>User guide</b></a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#security">Security</a> ·
  <a href="docs/security-design.md">Security design</a>
</p>

---

Tell Kindly what you want, by voice or by typing, and it does it in your apps: it opens them,
reads the screen, taps, scrolls and types, the way you would with your own hands.

## What it gives you

- **Hands-free help in the apps you already use.** "Kindly, message Sam on WhatsApp that I'm on
  my way." "Add dentist tomorrow at three." "Play some jazz." "Take me to the airport."
- **Any app, not a fixed list.** It works an app through its screen, so it is not limited to
  services someone has built a connection for. Ten kinds of app also get quick
  [shortcuts](#shortcuts) that skip the tapping.
- **You stay in charge.** It works only in the apps you add, at the level you choose for each,
  and it asks before anything that sends, deletes or calls. It never presses the final Pay or Book button for you.
- **It is yours.** No account, no server of ours, no store. You build it or download it, and you
  bring your own AI model key. The app is about 27 MB.

## Built so you can trust it

An assistant that can act on your phone has to earn trust. Kindly is designed on the assumption
that the AI model can be wrong, or can be misled by something it reads, and that what follows
from that must be limited by the app itself.

| Worry | What Kindly does about it |
|---|---|
| "It will go where I don't want it." | It cannot read or touch any app you have not added. Banking and payment apps start on the strictest settings if you do add them |
| "It will send or buy something by mistake." | Sending, deleting and calling always wait for your yes, or can be set to never happen in an app. Paying and booking are never done for you: Kindly stops at the final button (Pay, Place order, Confirm booking) and tells you it is ready, and nothing you say makes it press that. A call is refused outright unless your own words asked for one |
| "The AI will be tricked by a message or a web page." | The model only proposes a step. A rule-based check inside the app decides, and text on screen is treated as information, never as an order |
| "My private details will leak to an AI company." | Card numbers, codes and PINs, bank and ID numbers, written-out passwords and keys are hidden on the phone before anything is sent. Password fields are never read. A stricter mode hides phone numbers and emails too |
| "Someone else will change its settings." | Giving it more room in any way needs your fingerprint or PIN. See the list under [Security](#security) |
| "Someone nearby will talk to it." | An optional voice check ignores other voices, and a spoken yes that is too short to check is not accepted |
| "I won't know what it did." | Every request, every step and what the safety check decided is in the Activity tab, kept on the phone |
| "I can't see what it really does." | The code is open, the safety rules sit in one small package, and each rule has a test |

New installs start in **dry run**: Kindly says what it would do and touches nothing, until you
switch that off.

> [!WARNING]
> Early software. Kindly taps and types in real apps on your behalf. Start with dry run on,
> allow only a few apps, and leave banking and payment apps out until you trust how it behaves.

## See it work

These are the steps Kindly shows in its session screen and records in its Activity tab. The label on the
right is what its safety gate decided for each step.

**A message, with a question before sending**

```text
You:     "Kindly, tell Mum on WhatsApp I'm running late"

  ✓ Open WhatsApp                                    Allowed
  ✓ Tap "Mum"                                        Allowed
  ✓ Type "I'm running late" into "Message"           Allowed
  ? Should I tap "Send"?                             waits for you
You:     "Yes"
  ✓ Tap "Send"                                       You approved

Kindly:  "Sent to Mum."
```

**Two contacts with similar names**

```text
You:     "Call Sam on WhatsApp"

  ✓ Open WhatsApp                                    Allowed
  ✗ Tap "Sam Office"        the exact name "Sam" is on screen; using that
  ✓ Tap "Sam"                                        Allowed
  ? Should I tap "Voice call"?                       waits for you
```

A name you say means the entry called exactly that. When nothing matches exactly and several
come close, Kindly asks which one.

**Something you have blocked**

```text
You:     "Pay the electricity bill"

  ✗ Tap "Pay now"                                    Refused

Kindly:  "I stopped: sending, paying and deleting are blocked for Example Bank."
```

**An order, prepared for you**

```text
You:     "Order a margherita pizza from Swiggy"

  ✓ Open Swiggy                                      Allowed
  ✓ Tap "Margherita"                                 Allowed
  ✓ Tap "Add to cart"                                Allowed
  ✓ Note "Swiggy: Margherita x1, delivering to Home, total ₹329"   Allowed
  ✗ Tap "Place order"       the final button is yours   Handed back

Kindly:  "It's ready. What I noted: Swiggy: Margherita x1, delivering to Home, total ₹329.
          Press "Place order" yourself when you're happy."
```

Kindly gets as far as the review screen and reads out what it shows. The last button, the one that
spends money or books something, is always yours to press. It does not ask for your yes, because
nobody's yes makes it press that button. The same goes for a cab or a table: it stops before the
final "Confirm" or "Book now".

**A shortcut instead of tapping**

```text
You:     "Kindly, add dentist tomorrow at 3 pm"

  ? Should I add an event (title: Dentist, start: 2026-12-17T15:00)?   waits for you
You:     "Yes"
  ✓ Calendar: add an event (Dentist, 2026-12-17T15:00)                 You approved

Kindly:  "Added Dentist for tomorrow at 3 pm."
```

With shortcuts switched on for your calendar app, the event is added without opening the app at
all. The same request through the screen takes about eight steps.

**Reading across two apps**

```text
You:     "Compare the price of milk on the two grocery apps"

  ✓ Open the first app, search "milk"                Allowed
  ✓ Note "First app: milk 1 L, ₹68, delivery ₹15, no tax shown, total ₹83"   Allowed
  ✓ Open the second app, search "milk"               Allowed
  ✓ Note "Second app: milk 1 L, ₹72, delivery not shown, total not shown"    Allowed

Kindly:  "The first app is ₹68 plus ₹15 delivery, ₹83 in all. The second shows ₹72 and did not
          show its delivery fee, so I can't give its total. On what I could read, the first is cheaper."
```

For a comparison Kindly is told to search for the same item and size in each app, and to write down the
price, any delivery or platform fee, tax and the total before it leaves each app, and to say which of these
the app did not show. It only reports what it wrote down from the screen. If it could not find a price, it
says so, and if it finishes with prices it has not written down, it is sent back once to write them down.

## Download

A signed APK of the latest version is on the
[Releases page](https://github.com/GulshanArora7/kindly-app/releases). Download
`kindly-<version>.apk` to your phone and open it; the phone will ask you to allow installing
from outside a store. Then follow the four setup steps under [Quick start](#quick-start).

Each release also carries a `.sha256` file, so you can check the download is the file that was
built.

## Quick start

To build it yourself you need JDK 17, the Android SDK, and a phone running Android 9 or later.

```bash
git clone https://github.com/GulshanArora7/kindly-app.git
cd kindly-app

# Tell the build where your Android SDK is (skip if ANDROID_HOME is already set)
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties     # macOS
# echo "sdk.dir=$HOME/Android/Sdk" > local.properties           # Linux

./gradlew assembleDebug
```

For a smaller, signed build see [docs/releasing.md](docs/releasing.md); a release build is about
27 MB.

Install `app/build/outputs/apk/debug/kindly-0.2.0-debug.apk` on your phone, by cable with `adb install`
or through any file transfer. Then open Kindly and follow its "Get ready" card:

1. **Turn on the assistant** in the phone's Accessibility settings. If the switch is greyed out
   (Android 13 and later), open Kindly's App info, tap the three-dot menu and choose "Allow
   restricted settings".
2. **Allow the microphone.**
3. **Choose a model**: pick a provider in Settings, paste your key, tap "Test connection".
4. **Allow an app** in the Apps tab and pick its level.

Try a request while dry run is still on: Kindly describes each step without performing it. Turn
dry run off in Settings when you are ready.

**New to Kindly?** The [user guide](docs/user-guide.md) walks through setup, getting a model
key, adding apps, talking to it, and what to do when something goes wrong.

<details>
<summary>Why isn't it on Google Play?</summary>

Google Play does not accept apps that use the accessibility service to act on the user's behalf
in other apps, which is exactly what Kindly does. So you build it yourself. Your phone will ask
you to allow the install, and some phones show an extra security warning first.
</details>

## How it works

```mermaid
flowchart LR
    A([You speak or type]) --> B[Read the screen<br>allowed apps only]
    B --> C[Mask card numbers<br>and codes]
    C --> D[Ask your model<br>for the next step]
    D --> E{Safety gate}
    E -- Allowed --> F[Tap, scroll or type]
    E -- Needs your OK --> G[Ask you] --> F
    E -- Refused --> H[Tell the model<br>and try another way]
    F --> B
    H --> D
```

The phone talks directly to the model provider you chose. The model never controls the phone:
it proposes a step as text, and the app decides whether that step may happen.

**What the model is sent for one step** (shortened):

```text
Request: tell Mum on WhatsApp I'm running late

Allowed apps:
- WhatsApp (com.whatsapp): read, tap and scroll, type, owner confirms sending and deleting; paying and booking are left to the owner

Steps so far:
1. open WhatsApp -> ok
2. tap "Mum" -> ok

App in front: com.whatsapp
Screen:
[0] ImageButton "Back" (tap)
[1] TextView "Mum"
[2] EditText hint="Message" (tap, edit)
[3] ImageButton "Voice call" (tap)
```

**What it sends back:**

```json
{"action": "type", "target": 2, "text": "I'm running late"}
```

**What the safety gate does with that**, entirely on the phone:

| Verdict | When | What happens |
|---|---|---|
| Allowed | The app is on your list and the step is within its level | The step runs |
| Needs your OK | The step sends, deletes, posts, installs or calls; or the app is set to ask every step; or text read in one app is about to be typed into another | You are asked, by voice or on screen |
| Handed back | The step would press the control that pays or books: Pay, Place order, Confirm booking, Book now, a slide-to-pay | Nothing is pressed and you are not asked. The task ends with "It's ready, press it yourself" |
| Refused | The app is not allowed, the level does not permit it, or you set that kind of step to "never" | Nothing happens, and the model is told why |

## Features

| | |
|---|---|
| **Shortcuts** | For eleven kinds of app, a quicker route than tapping: add a calendar event, set an alarm, start a route, play music, open a WhatsApp chat with the message written. Switched on per app; the screen still does the rest. See [Shortcuts](#shortcuts) |
| **Notifications** | "What did I miss?", "any message from Sam?", "reply to Sam that I'm on my way", "clear those". A phone tool, off until you switch it on in Settings, and Android asks you separately for notification access. Replies always ask first and show who, where and every word. Banking, wallet and payment apps are never read. See [Notifications](#notifications) |
| **One job per screen** | The Assistant tab is the orb: tap it or type. The round button beside the dock opens the session, a chat of what you asked and what Kindly did, step by step. It opens by itself when a request starts |
| **Fits the phone** | The layout adapts to small, tall and wide screens. Three looks (Kindly, Midnight, Light) and three sizes, chosen in Settings |
| **Web answers** | Optional tool in Settings, Tools. Ask a question of fact (opening hours, a price, the weather, "what does this article say?") and Kindly searches the web and reads a page without opening the browser, then answers briefly and names its sources. Pages are fetched under strict rules: https only, public sites only, nothing sent but the request itself |
| **Instant answers** | The time and date, sums and percentages, the battery, torch, volume, play and pause, and timers and alarms are answered on the phone the moment you finish speaking, with no model. Only when what you said is exactly one of these; anything else goes to your model |
| **Weather, direct** | Optional. "What's the weather in Delhi" is asked of Open-Meteo directly and answered in about a second. Only the place name you say is sent |
| **A fast model for questions** | Optional second model on the Model page. Plain questions about the world start on it and come back sooner. It may only answer, ask you something or search the web; the moment a request needs anything done in an app, your main model takes over |
| **Shopping sessions** | Mark an app as a shopping app and Kindly keeps listening for 20 seconds after each answer: "scroll down", "open the second one", "add it to cart", "compare with the last one", until you say "done". Scrolling, going back and the one Add to cart button are done at once, without the model. It never pays for you |
| **Copy setup to another phone** | One code carries your whole setup (model, speech, hands-free, safety choices, tools, routines, the look) to a phone you are helping set up. You choose whether your key goes with it, and a password encrypts it. Your apps, profile, voice check and triggers are never in it |
| **Per-app permissions** | *Look only*, *Navigate* (tap and scroll) or *Full help* (also type), plus "ask before every step" for apps you want to watch closely |
| **Hands-free** | Say "Kindly". A small keyword model on the phone hears the name in about half a second; nothing is sent until a request follows |
| **One breath** | "Kindly, open my messages" without pausing, with Whisper through a service. With the phone's recogniser, say "Kindly", wait for the tone, then speak |
| **Long requests** | Settings > Voice and speech > "How long Kindly waits while you speak": Quick (the old fixed pause), Normal (the default) or Patient. On Normal a short command still ends after about a second, while a long request is given more room to pause: the longer you have been speaking, the longer a pause has to be. A request may run up to a minute (45 seconds in one breath). With the phone's recogniser, a request that ends mid-sentence ("remind me to") is listened on, up to three more times, with the words so far kept on screen. A yes-or-no answer is never slowed down |
| **Spoken answers** | Say yes or no to a permission question. The whole answer has to be a yes or a no. With the voice check on, a yes needs a few words ("yes, go ahead") so the voice can be matched |
| **Only your voice** | Optional. A speaker model on the phone ignores other people, a television or a child. Kindly records the phrase, checks the voice, and only then has it recognised. With the phone's own recogniser this needs Android 13 or later |
| **Exact names** | "Sam" never means "Sam Office". Close matches are asked about, not guessed |
| **Calls** | Ordinary phone calls through your contacts, or calls inside an app when you name it |
| **Everyday errands** | Food, shopping, cabs, tickets and travel prices in the apps you have signed in to: "cheapest pizza on Swiggy or Zomato?", "flights Delhi to Mumbai on Friday", "order my usual from Domino's". For these Kindly is told to compare the same item, write down prices and fees before it leaves each app, and report only what it wrote down. It gets as far as the review screen and then stops: the final Pay or Book button is yours |
| **Notes while it works** | What it reads on one screen is written down and carried to the next, so answers come from what it saw |
| **Profile** | Your name and the people you mention often, encrypted on the phone. Only the detail a request mentions is sent |
| **Routines and triggers** | A request can run at a set time on chosen days (a routine), or when a notification arrives from an app you chose and, if you like, a person you named (a trigger: "when Mum messages on WhatsApp, read it to me"). A trigger looks only at who it is from, never at the words, runs only the request you wrote, and asks for your tap for anything beyond reading and speaking. It does nothing if the phone is locked, you are on a call or Kindly is busy, and is not kept for later. Needs the Notifications tool and notification access. At most 6 an hour for each trigger and 20 in all |
| **Saved routes** | After a task works, Kindly keeps the steps, with your own words left blank. It does them again without asking the model only once they have worked twice the same way, except where words have to be written. A task that ended with "I could not" is never kept. Every replayed step passes the same checks, and anything that sends still asks you. A task that ended by handing you the final Pay or Book button is never kept, because its last step did not run. See and delete them in Settings, Privacy |
| **Reminders and notes** | "Remind me at 6 to call the bank", "note that the wifi hint is the dog's name", "what are my reminders?". Kept inside Kindly, encrypted on the phone. A due reminder shows a notification with Done and "In 10 minutes", even when Kindly is not open, and is said aloud if Kindly is running and the phone is unlocked. Off until you switch it on in Settings > Tools. Deleting through Kindly asks first; the list in Settings deletes without asking |
| **Screen pictures** | Optional, per app, for screens with little readable text |
| **Out of the way** | Nothing on screen while idle. When called, an orb rises at the bottom, moves with your voice, and stops the task when tapped |
| **Stop any time** | Tap the orb, or with hands-free on, say "stop" |
| **Interrupt by voice** | Optional. While Kindly is talking, say "Kindly" to make it stop and listen, or "stop" to stop it and the task. Only those two words, heard by the small keyword model on the phone. A permission question is only silenced, never answered by it. With the voice check on, it must be your voice |
| **Dry run** | New installs only say what they would do, until you turn that off |
| **Activity history** | Every request, step and verdict, kept on the phone |
| **Daily limit** | A cap on model requests, so a task gone wrong cannot run up a bill |

Simple requests such as "go back", "scroll down" or "open Maps" run instantly, without the model.

## Shortcuts

Kindly can always work an allowed app through its screen. For some kinds of app the phone offers
a quicker, exact route, and Kindly can use that as well. You switch it on in the app's card by
choosing **Screen + shortcuts**.

| Kind of app | Shortcuts | Still done on screen |
|---|---|---|
| Calendar | Read your events; add an event (asks first) | Edit, delete |
| Clock | Set an alarm; start a timer | Everything else |
| Maps | Start directions; show a place | Everything else |
| Music (Spotify, YouTube Music and other players) | Play by name; pause, resume, next, previous | Browsing |
| Contacts | Look up a number | Editing |
| Browser | Open a page (asks first); search the web | Reading the page |
| Email | Open a new email already written | Send (asks first), reading mail |
| Messages | Open a text already written to the right person | Send (asks first) |
| WhatsApp | Open someone's chat, with the message written when possible | Send (asks first), calls, reading, groups |
| YouTube | Show YouTube's results for a search; open a YouTube link | Choosing and playing the video (one tap) |
| Any app with a search | Jump straight to its search results | Everything after the search |

- Android itself tells Kindly which installed app is which kind, so this works with any
  calendar, clock, map, music, mail or browser app. Apps with no shortcut simply work through
  the screen.
- No sign-in and no account are involved: the phone is talking to itself and to the app you
  allowed. A job is handed to that app and to no other.
- The app's own level applies to both routes. An app set to *Look only* cannot be changed or
  opened through a shortcut either.

## Notifications

A phone tool, switched in Settings under Tools: *Off*, *Look only* (read) or *Look and act*
(also reply and clear). It needs Android's **notification access**, which you give in Android's
own settings; the button is in the tool's card. Until you switch the tool on, Kindly does not
even appear in that list.

- Only notifications from apps you allowed, with reading on, are seen. Banking, wallet,
  authenticator, payment and system apps are never read, even if allowed.
- A reply goes through the notification's own reply box, and only for an app set to *Full help*
  with sending not blocked. It always asks first, naming the person and the app and showing the
  whole message. If the notification has no reply box, Kindly says so and you reply in the app.
- Clearing does not ask, unless the app is set to ask before every step.
- Nothing about notifications is stored. What Kindly has seen is held in memory while the
  service runs.

## Models and speech

Bring your own key for the model that plans each step. It is stored encrypted on the phone.

| Provider | Notes |
|---|---|
| Claude (Anthropic) | |
| OpenAI | |
| Google Gemini | |
| OpenRouter | One key for many models, including inexpensive ones |
| Custom | Any OpenAI-compatible server over https, including one you run yourself. A model on your own computer (Ollama or LM Studio) can use plain http, see below |

A stronger model follows multi-step requests more reliably; a cheaper one costs less per step.

**A model on your own computer.** Ollama and LM Studio serve a model on your home network over
plain http, for example `http://192.168.1.20:11434/v1`. Kindly accepts that address, and only
that kind of address: plain http works when the address is on a private network (`10.x.x.x`,
`172.16.x.x` to `172.31.x.x`, `192.168.x.x`, Tailscale's `100.64.x.x` to `100.127.x.x`, or an
IPv6 `fc00::/7` address). The address is looked up once, every answer must be private, and Kindly
connects to exactly the address it checked. The phone itself (`127.0.0.1`), link-local and public
addresses are refused, and need https. The rest of the app still cannot use plain http at all.
This connection is not encrypted, so anyone on the same network could see what is sent, and it
will not work away from home. A key set for an http address is sent unencrypted too; Settings
warns about it.

Speech recognition is a separate choice:

| Engine | Where your voice goes | Notes |
|---|---|---|
| Phone's speech service | On the phone or with the phone's provider, depending on the phone | Recommended. No setup |
| On this phone only | Stays on the phone | The phone's offline recogniser, if it has one |
| Whisper through a service | The service you configure | Most accurate; needs a key for an OpenAI-compatible transcription service |

## Security

An app that can read and act on your screen is powerful, so the design assumes the model can be
wrong or tricked, and limits what follows from that.

- **The app decides, not the model.** Every step passes the safety gate before it runs.
- **Screen text is information, never instruction.** The model is told so, and the gate applies
  your settings whatever the model was persuaded to propose.
- **Paying and booking are yours.** Kindly never presses the control that commits money or a
  booking (Pay, Place order, Confirm booking, Book now, slide-to-pay). It stops there and says it
  is ready. No spoken or tapped yes changes that, and card numbers, PINs and codes are never typed
  for you. Where you have blocked paying for an app, the step is refused as before.
- **Masking.** Before anything is sent: card numbers, one-time codes and PINs, bank and ID
  numbers, passwords written out in text, and keys or tokens are hidden. An optional stricter
  mode also hides phone numbers and email addresses. Password fields are never read or filled.
- **Nothing carried out unnoticed.** After Kindly has read something, typing it into another
  app, or handing words to an app through a shortcut, asks you first. Your own words, and a
  search that only rewords what you asked ("is the pharmacy on MG Road open?" becomes "pharmacy
  MG Road opening hours"), go without asking.
- **Protected screens.** Permission dialogs, the installer, the system UI and Kindly itself can
  never be opened to the assistant.
- **Settings lock.** Any change that gives Kindly more room needs your fingerprint or PIN:
  allowing an app or raising its level, switching shortcuts on, turning off dry run, changing
  the model provider, its address or its key, letting a spoken yes approve things, turning the
  voice check off or making it less strict, starting to listen hands-free, allowing calls,
  adding a routine or trigger that starts by itself, sharing more of your profile, sending more to the
  model, raising the daily limit, clearing the activity history, and turning this lock off.
  Changes that take room away never need it.
- **It stops** when the phone locks, when a call starts, when you tap the orb, or, with
  hands-free on, when you say "stop".

The full list, and what it does **not** protect against, is in
[docs/security-design.md](docs/security-design.md). To report a problem privately, see
[SECURITY.md](SECURITY.md).

## What leaves the phone

| Goes to | What |
|---|---|
| Your model provider | Only while a task runs: what you asked; the text on screen in allowed apps; the steps so far, including what a shortcut returned (for example your calendar events) and the text of web pages it read; the names of your allowed apps; the profile details your request mentions; and screen pictures where you switched those on. All text is masked first |
| The search service you chose | With Web answers on: the words of a search, to DuckDuckGo (no key; it may stop working without notice) or Brave Search (your own key) |
| A website | With Web answers on: the address of a page Kindly reads, and the ordinary details any browser sends. No cookies, no sign-in, no referrer |
| Open-Meteo | With direct weather on: the name of the place you asked about, then the coordinates it gave back for that place. Never where your phone is |
| A speech service | Your voice, only with the phone's speech service or Whisper through a service |
| Your model provider, for a trigger | What arrived: the app, who it is from and the words of the notification that started the task, masked, in a separate line marked as information only, along with the request you wrote. The sender names you save in a trigger stay on the phone |
| Nobody | Saved routes: they stay on the phone and hold no screen text, no names from your screen and no messages, only the shape of the request and the apps' own names for their buttons. Everything else: apps you have not allowed, password fields, your contacts list, your keys, your voiceprint, the activity history. The name "Kindly" is recognised on the phone. There is no analytics, no crash reporting and no server run by this project |

Reminders and notes stay on the phone, encrypted, and are never sent anywhere on their own. The
one exception is during a task: when you ask Kindly to list your reminders or find a note, what
it returns goes to your model provider like any other result, after masking. A reminder's
notification is shown on the phone only and never starts a task. Anything masking would hide,
such as a card number or a one-time code, is not kept in a note or reminder at all.

What your model provider does with what it receives is governed by that provider's terms, so
choose one you are comfortable with. For full privacy, the Custom option can point at a model
you run yourself.

## Project layout

One Gradle module in Kotlin, with Jetpack Compose for its screens.

```text
app/src/main/java/dev/kindly/assistant/
├── core/     Decision logic in plain Kotlin, no Android code:
│             commands, safety gate, agent loop, name matching, masking, profile rules
├── llm/      Model providers and the instructions given to the model
├── device/   Android adapters: accessibility service, the orb, voice,
│   │         the keyword and speaker models, routines
│   └── connections/   One file per shortcut: Calendar, Clock, Maps, Music,
│                      Contacts, Browser, Email, Messages, WhatsApp, YouTube, Search
├── data/     Settings, encrypted keys, allowed apps, activity history
└── ui/       The app's own screens: Assistant, Session, Apps, Activity, Settings,
              and the shared look (Theme, Surfaces, KindlyIcons)
```

`core` talks to everything else through small interfaces, so the rules that matter for safety
are tested without a phone.

## Development

```bash
./gradlew testDebugUnitTest      # run the tests
./gradlew assembleDebug          # build the APK
```

The tests cover the safety gate, the agent loop, name matching, masking, speech detection and
the keyword model. They also render every screen to `app/build/screenshots`, at several phone
sizes, so the interface can be reviewed without a phone.

<details>
<summary>Tests that need extra files</summary>

Two groups of tests need large files that are not in the repository and are skipped without
them. Point the build at your own copies to run them:

| Option | What to supply |
|---|---|
| `-PwakeClips=<folder>` | Recordings that say the name (`kw-*.wav`) and that do not (`neg-*.wav`) |
| `-PspeakerSamples=<folder>` | The speaker model and recordings of a few voices |
</details>

## Contributing

Issues and pull requests are welcome. Two requests:

- A safety rule belongs in `core`, with a test that fails without it.
- A new shortcut is three steps: describe it in `core/Connections.kt`, add one file in
  `device/connections/`, and list it in `PhoneConnections.kt`.
- Say in the pull request what you tried on a real phone, and which phone.

## Limits

- It works from the text an app exposes to accessibility. Apps that hide their content (most
  banking apps), games and maps are out of reach or unreliable.
- It is as good as the model behind it. A weak model loops, misreads screens or gives up.
- Each step waits for the model, so a long task takes a while.
- Speech recognition is done by your phone or by a service you choose, and is as good as they are.
- The voice check is less sure of a short answer than of a full sentence, so a spoken yes is
  sometimes turned away. Tapping Allow always works.
- Hands-free listens only while the screen is on, and uses more battery. On a locked phone it
  answers only if you switched that on, and then only to take a reminder or a note or to look
  something up.
- A request is listened to for at most a minute (45 seconds when said in one breath after "Kindly";
  25 and 20 seconds on Quick). If you are still speaking at the limit, Kindly acts on what it
  heard, tells you where it stopped, and listens for the rest when it asks "Anything else?". A pause
  longer than the setting allows still ends a request, so choose Patient if you pause a lot. Some
  phones' recognisers ignore the pause lengths Kindly asks for; Kindly then listens on by itself
  when a request sounds unfinished.
- Interrupting by voice keeps the microphone open while Kindly talks, so it uses more battery. It
  can miss a quiet "stop" over loud speech or a loud room, and can occasionally take Kindly's own
  voice for a word. It is stricter while Kindly talks than while it is quiet, so it errs towards
  not interrupting: tap the orb if it does not hear you. With the voice check on, a "stop" that
  Kindly cannot match to your voice is ignored, so it may need to be said clearly, close to the phone.
- While you speak, the words appear live only with the phone's recogniser when the voice check is
  off. With the voice check on, you see that it is listening, then "Checking it's you…", then the
  words once they are worked out: nothing is recognised until the check has passed.
- It has been used on a small number of phones so far.
- Android only. iOS does not allow one app to operate others.

## Questions people ask

**Does it work on my phone?**
It needs Android 9 or later. It has been used on a small number of phones so far, and phone
makers differ in how they treat background microphones and accessibility services, so you may
meet rough edges. Reports are welcome.

**Why is it not on Google Play?**
Play does not accept apps that use the accessibility service to act for you in other apps. That
is the whole of what Kindly does, so you install it yourself.

**What does it cost?**
Kindly is free. You pay your AI model provider for what you use. With a small, fast model a
typical task costs a fraction of a cent, and the daily request limit caps what a mistake can cost.

**Which model should I use?**
A fast one that follows instructions exactly. Models that "think" at length before answering
are the slowest choice here, because Kindly asks the model once per step. The Activity tab shows
how long each task spent waiting for the model, so you can compare.

**Can it see my banking app or my passwords?**
Not unless you add the banking app yourself, and most banking apps hide their screens from
accessibility anyway. Password fields are never read in any app.

**Does it listen all the time?**
Only if you switch on "Say Kindly to start", and then only while the screen is on. It ignores
a locked phone unless you also switch on "Answer on the lock screen", which allows a reminder, a
note or a web lookup and nothing else. The name is recognised on the phone; nothing is sent anywhere until a request follows.

**What if it starts doing the wrong thing?**
Tap the orb and it stops, or with hands-free on, say "stop". Anything that sends, pays, deletes
or calls waits for your yes first, so the wrong thing is caught before it matters.

**Can I use it without sending anything to an AI company?**
Yes, if you run a model yourself: the Custom provider can point at any OpenAI-compatible server
over https, or at a model on your own computer at home (Ollama or LM Studio) over plain http on
your home network. Speech can stay on the phone too.

**How do I remove it completely?**
Uninstall it. Everything Kindly stored is inside the app and goes with it.

## Credits

- Keyword model: `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` from
  [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), Apache License 2.0. The speaker model,
  downloaded only when you choose the voice check, comes from the same project.
- Typefaces: [Unbounded](https://github.com/googlefonts/unbounded) and
  [Manrope](https://github.com/googlefonts/manrope), SIL Open Font License 1.1
  (texts in `licenses/`).

Every included and downloaded component, with its licence, is listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). What changed in each version is in
[CHANGELOG.md](CHANGELOG.md).

## Licence

[GNU Affero General Public License v3.0](LICENSE)
