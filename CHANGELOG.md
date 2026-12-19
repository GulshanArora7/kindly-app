# Changelog

What changed in each version of Kindly, newest first.

## 0.3.0

Kindly answers simple things at once, stays with you while you shop, is lighter on the battery,
and has a new look.

**New**

- **Instant answers.** The time and date, sums and percentages, the battery, torch, volume, play
  and pause, and timers and alarms are answered on the phone with no model. Only when what you
  said is exactly one of these.
- **Weather, direct.** Optional. "What's the weather in Delhi" is asked of Open-Meteo directly.
  Only the place name you say is sent.
- **A fast model for questions.** An optional second model on the Model page. Plain questions
  start on it. It may only answer, ask or search the web; anything done in an app stays with your
  main model.
- **Shopping sessions.** Mark an app as a shopping app and Kindly keeps listening for 20 seconds
  after each answer until you say "done". "Scroll down", "go back" and "add it to cart" are done
  at once. It never pays for you.
- **Copy setup to another phone.** One code carries your whole setup to a phone you are helping
  set up. You choose whether your key goes with it, and a password encrypts it. Your apps,
  profile, voice check and triggers are never in it.
- **A new look.** Three themes with one set of shapes: Kindly (deep navy with violet light and a
  lime accent), Midnight and Light. They replace Plum and Ember. Every icon is now Kindly's own.

**Better**

- **Lighter on the battery.** While listening for its name Kindly asks the phone for its state a
  few times a second where it asked fifty, and reads the microphone a tenth of a second at a time.
  Listening pauses in battery saver and under 20 percent; the button still works.
- **No more heat on a locked phone.** If the phone refuses the microphone on the lock screen,
  Kindly leaves it alone until the phone is unlocked.
- **The Activity tab** shows whether a request was instant, on the fast model or on the task model.
- **The bubble** says when a shopping session is still listening.

## 0.2.0

Kindly can now do things without tapping through an app, starts by itself when something
arrives, and is quicker at what you ask it often.

**New**

- **Tools**, a new page in Settings. Each is off until you switch it on, at the level you choose.
  - **Notifications.** "What did I miss?", "reply to Sam that I'm on my way". Only from apps you
    allowed, never from banking or payment apps. A reply always asks first and shows the whole text.
  - **Reminders and notes**, kept inside Kindly and encrypted on the phone. "Remind me at 6 to
    call the bank", "note that the plumber comes Tuesday".
  - **Web answers.** Looks something up and reads a page without opening the browser, and names
    its sources. Search works with no key, or with your own Brave Search key.
- **Triggers.** "When Mum messages on WhatsApp, read it to me." Beside routines in Settings. A
  task started this way may read and speak; anything else asks, and only a tap counts as yes.
- **Saved routes.** After a task has worked twice the same way, Kindly repeats the taps without
  asking the model for each one. Every repeated step still passes the safety check. You can see
  and delete what it has learned.
- **Errands.** Comparing prices across your apps, ordering, booking and looking up travel are
  done with more care: prices and fees are noted on each screen before leaving it, and never made up.
- **A model on your own computer.** Ollama or LM Studio on your home network, so nothing goes
  to an AI company.
- **Interrupting by voice.** Say "stop" or "Kindly" while it is talking.
- **Long requests.** Kindly waits through a pause in the middle of a sentence, and a new setting
  chooses how patient it is.
- **A YouTube shortcut**: straight to the results for what you asked. Searches in Amazon and
  Flipkart open straight on the shop's results page too.
- **Answering on the lock screen**, if you switch it on: with the screen lit, Kindly takes a
  reminder or a note and looks things up, and does nothing else until you unlock.
- **A Hands-free page** in Settings, for everything about when Kindly listens and to whom.

**Changed**

- **Kindly no longer presses the final Pay, Place order or Book now button**, even if you say
  yes. It gets everything ready and hands that last step to you. Sending, deleting and posting
  still ask first and then go ahead.
- Card, expiry, CVV, PIN and one-time-code fields are never typed into.
- A question before typing or sending now shows the whole text, and a long one scrolls.
- While your voice is being checked, the screen says what is happening.
- Kindly finishes a long spoken answer before it listens again, instead of cutting itself off.
- A search box may be tapped even when a button called "Search" is on the same screen, and
  Enter is pressed through the keyboard's own Search key.
- A test build shows when it was built, at the foot of Settings.

**Not yet tried widely**

This version has many automated tests but has been used on very few phones. The parts most
likely to need adjusting on yours are notification replies, saved routes in apps that do not
name their buttons, triggers, and adding to a cart after a search.

## 0.1.0

The first public version.

**What it does**

- Carries out spoken or typed requests in the apps you allow, by reading the screen and tapping,
  scrolling and typing.
- Hands-free: say "Kindly" and it listens. The name is recognised on the phone.
- Shortcuts for ten kinds of app (calendar, clock, maps, music, contacts, browser, email, text
  messages, WhatsApp, and in-app search), switched on per app.
- Phone calls through your contacts, and calls inside apps.
- A profile, kept on the phone, so it can call you by name and know who "my wife" is.
- Routines that run a request at a set time.
- A session view of what you asked and what it did, with every step, opened from the round
  button beside the dock.
- Three looks (Plum, Ember, Light) and three sizes.

**How it keeps you in charge**

- Works only in apps you add, at the level you choose for each.
- Asks before sending, paying, deleting and calling. A call is refused unless you asked for one.
- Starts in dry run.
- Masks card numbers, codes, bank and ID numbers, passwords and keys before anything is sent to
  the model. An optional stricter mode also hides phone numbers and email addresses.
- Stops when the phone locks, when you tap the orb, or, with hands-free on, when you say "stop".
- Giving it more room in any way needs your fingerprint or PIN.
- Optional voice check, so only your voice can give requests. With the phone's own recogniser it
  needs Android 13 or later.

**Speech**

- Uses the phone's own speech recogniser, offline where the phone supports it, or Whisper
  through a service you configure. Whisper no longer runs on the phone itself: the models small
  enough to ship misheard too much.

**Known limits**

- Apps that hide their content from accessibility, such as most banking apps, are out of reach.
- Tested on a small number of phones so far.
