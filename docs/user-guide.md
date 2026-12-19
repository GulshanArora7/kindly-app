# Kindly user guide

This guide takes you from installing Kindly to your first request, and then through the
settings worth knowing. It uses the names of buttons and settings as they appear in the app.

- [1. Install it](#1-install-it)
- [2. First setup](#2-first-setup)
- [3. Get a model key](#3-get-a-model-key)
- [4. Add your apps](#4-add-your-apps)
- [5. Your first request](#5-your-first-request)
- [6. Talking to Kindly](#6-talking-to-kindly)
- [7. Answering its questions](#7-answering-its-questions)
- [8. Speech and the voice check](#8-speech-and-the-voice-check)
- [9. Safety settings](#9-safety-settings)
- [10. Shortcuts, saved routes and your profile](#10-shortcuts-saved-routes-and-your-profile)
- [11. Tools: notifications, reminders and web answers](#11-tools-notifications-reminders-and-web-answers)
- [12. Things that start by themselves](#12-things-that-start-by-themselves)
- [13. Shopping, ordering and booking](#13-shopping-ordering-and-booking)
- [14. When something goes wrong](#14-when-something-goes-wrong)

## 1. Install it

You need a phone with Android 9 or later.

**From the Releases page.** Download `kindly-<version>.apk` from the
[Releases page](https://github.com/GulshanArora7/kindly-app/releases) on your phone and open it.
Android asks whether to allow installing from this source. Allow it, then tap Install.

**Or build it yourself.** See [Quick start](../README.md#quick-start) in the README.

Kindly is not on Google Play, because Play does not accept apps that operate other apps for you.

## 2. First setup

Open Kindly. After the welcome pages, the Assistant tab shows a "Get ready" card with four
steps. Each has a button that takes you to the right place.

1. **Turn on the assistant.** Tap "Open settings", find "Kindly assistant" under Accessibility
   and switch it on. This is what lets Kindly read the screen and tap for you.

   If the switch is greyed out (Android 13 and later): open your phone's Settings → Apps →
   Kindly, tap the three dots in the top corner, and choose "Allow restricted settings". Then go
   back and switch it on.

2. **Allow the microphone**, so you can speak to it.

3. **Choose a model.** See the next section.

4. **Allow an app.** See [section 4](#4-add-your-apps).

When all four are done, the card disappears and the orb is ready.

## 3. Get a model key

Kindly does not come with an AI model. You connect it to one with your own key, and you pay
that provider for what you use. A typical request costs a fraction of a cent with a small model.

1. Create an account with a provider. Kindly supports Claude (Anthropic), OpenAI, Google Gemini,
   OpenRouter, and any OpenAI-compatible server.
   OpenRouter is a simple place to start: one key gives access to many models.
2. Create an API key on the provider's website and copy it.
3. In Kindly, open **Settings → Model**.
4. Choose your provider, paste the key, and type the model's name as that provider lists it.
5. Tap **Save changes**, then **Test connection**. It tells you whether the key and model work.

**Which model?** Pick a fast one that follows instructions closely. Kindly asks the model once
for every step, so a model that thinks for a long time makes every task slow.

Your key is stored encrypted on your phone and is sent only to the provider you chose.

**A model on your own computer.** If you run Ollama or LM Studio at home, choose **Custom** and
enter its address, such as `http://192.168.1.20:11434/v1`. Plain `http` is accepted only for an
address on your home network. The screen warns you that this connection is not encrypted: use
it only on a network you trust. It does not work away from home.

### Setting up someone else's phone with a setup code

If you are helping family or friends try Kindly, you can hand them your whole setup. In
Settings open **Copy setup to another phone**, tap **Make a code**, and send it. On their phone
they open the same page, tap **Paste a code** and paste it in.

The code carries the model, speech, hands-free, safety choices, tools, routines and the look.
It never carries your apps, your profile, your voice check or your triggers: they add their own
apps, turn on the assistant and allow the microphone themselves. Routines that arrive in a code
always ask before they start.

**Include my model key** decides whether your key goes too. With it on they can start at once,
and anyone who has the code can use your key, so set a password, tell it to them another way,
and use a key with a small spending limit. With it off they enter their own key.

## 4. Add your apps

Kindly can only see and touch apps you add. Everything else on your phone is invisible to it.

1. Open the **Apps** tab and tap **Add app**.
2. Pick an app from the list.
3. Tap the app's row to open its options.

**How much Kindly may do in this app**

| Level | What it can do |
|---|---|
| Look only | Read the screen to answer your questions. It touches nothing |
| Navigate | Also tap and scroll |
| Full help | Also type, such as searches and messages |

**Before it sends, pays or deletes**

- **Ask me**: Kindly stops and asks you first. This is the default.
- **Never allow**: Kindly refuses those steps in this app.

**Ask before every step** makes Kindly wait for your OK on every tap. Use it for an app you want
to watch closely.

Start with two or three everyday apps. Leave banking and payment apps out until you trust how
Kindly behaves. If you do add one, it starts on the strictest settings.

To remove an app, open its row and tap "Remove".

## 5. Your first request

New installs start in **dry run**: Kindly tells you what it would do, and touches nothing.

1. On the Assistant tab, tap the orb and say something simple, such as "Open Maps".
   You can also type in the bar at the bottom.
2. The **Session** screen opens and shows each step as Kindly works.
3. In dry run you will see the steps described but not carried out.

When you are comfortable, switch dry run off under **Settings → Safety**. Your phone will ask
for your fingerprint or PIN, because this gives Kindly more room.

## 6. Talking to Kindly

**In the app**

- Tap the orb on the Assistant tab and speak, or type in the bar.
- The round **K button** beside the tabs opens the Session: what you asked and what Kindly did.
  It opens by itself when you ask something.
- The **Activity** tab keeps the full history.

**From anywhere, hands-free**

Switch on **Settings → Hands-free → Say "Kindly" to start**. Then, with the phone unlocked
and the screen on:

1. Say "Kindly".
2. Wait for the short tone.
3. Say what you want.

An orb rises at the bottom of the screen while it listens and works. The name is recognised on
your phone; nothing is sent anywhere until a request follows it.

On the same page:

- **Keep a button on screen** puts a small round button over your other apps, to tap and talk
  without saying the name.
- **Answer on the lock screen** lets Kindly answer to its name while the phone is locked, as
  long as the screen is lit. There it will only take a reminder or a note and look something
  up. It opens no app and reads no messages until you unlock. It does not listen while the
  screen is dark.

**Long requests.** Kindly waits through a pause in the middle of a sentence. If it still cuts
you off, choose **Patient** under Settings → Voice and speech → "How long Kindly waits while
you speak".

**Stopping and interrupting**

- Tap the orb. It shows a stop mark while Kindly is working.
- With hands-free on, say "stop".
- With **Interrupt Kindly by voice** on (Settings → Hands-free), you can cut in while it is
  talking: "stop" stops it, and "Kindly" stops it and listens for what you say next. Other words
  do not interrupt it.

Kindly also stops by itself when the phone locks or a call starts.

## 7. Answering its questions

Before a step that sends, pays, deletes or calls, Kindly shows a card that says what it is about
to do, with **Allow** and **Cancel**.

- **Tap** Allow or Cancel. This always works.
- **Or say** "yes" or "no", if **Answer prompts by voice** is on under Voice and speech.

If "Only respond to my voice" is on, say **"yes, go ahead"** and not only "yes". One word is too
short for Kindly to recognise your voice. If it does not accept your answer, tap Allow.

The card shows the whole text that is about to be typed or sent. A long one scrolls.

**Paying is different.** Kindly never presses the final Pay, Place order or Book now button,
even if you say yes. It gets everything ready and tells you to press that button yourself. See
[section 13](#13-shopping-ordering-and-booking).

## 8. Speech and the voice check

Under **Settings → Voice and speech → Speech recognition** you choose what turns your voice
into words:

| Engine | Use it when |
|---|---|
| Phone's speech service | Recommended. It is what your phone uses for voice typing |
| On this phone only | You want your voice to stay on the phone. Not every phone has it |
| Whisper through a service | You want the highest accuracy. Needs a key for a transcription service, and your voice is sent to that service |

Start with the first. If it does not understand you well, try the others.

**Only respond to my voice**

This makes Kindly ignore other people, a television or a child.

1. Under Settings → Hands-free, tap **Set up my voice**.
2. Say the four short phrases it shows, in your normal voice, somewhere quiet. Speak only when
   it says "Listening now".
3. The check switches on when it finishes.

The voice check and its settings are under **Settings → Hands-free**. With the phone's own speech engines this needs Android 13 or later. If Kindly turns you away too
often, choose **Relaxed**. If other voices get through, choose **Strict**.

## 9. Safety settings

Under **Settings → Safety**:

- **Dry run**: Kindly says what it would do and touches nothing.
- **Lock settings**: any change that gives Kindly more room asks for your fingerprint or PIN.
  Leave this on.
- **Daily request limit**: the most requests Kindly may send to the model in a day, so a task
  that goes wrong cannot run up a bill.

Under **Settings → Privacy**:

- You can see which protections are on.
- **Hide phone numbers and emails too** hides those from the model as well. Card numbers,
  one-time codes, bank numbers and passwords are always hidden.

A small "i" in the corner of a card shows a short note about the settings in it.

## 10. Shortcuts, saved routes and your profile

**Shortcuts.** For some apps Kindly can take a quicker route than tapping, for example adding a
calendar event or setting an alarm. Open the app's row in the Apps tab and choose
**Screen + shortcuts**. If the option is not there, that app has no shortcuts and works through
the screen.

Shopping apps that are known to need it (Amazon and Flipkart) open straight on their results
page when you ask Kindly to search in them, and YouTube has its own shortcut too.

**Saved routes.** When the same kind of request has worked twice the same way, Kindly remembers
the taps and repeats them the third time without asking the model for each one, which is much
quicker. Every repeated step is still checked, and sending still asks you. Under **Settings →
Privacy → Saved routes** you can see what it has learned ("Learning" or "Ready"), delete any
of it, or switch the feature off. Nothing from your screen is kept: no names, no messages.

**Profile.** Under **Settings → Profile** you can tell Kindly your name and who you mean by
words like "my wife" or "mum". Use each person's name exactly as it is saved in your contacts.
Entries marked **Private** are never sent to the model.

**Phone calls.** Ordinary calls are off until you switch on **Settings → Phone calls → Let
Kindly place phone calls**. Kindly asks before every call.

**Look and size.** On the Settings tab, the **Appearance** card lets you choose Kindly, Midnight or
Light, and Compact, Regular or Large.

## 11. Tools: notifications, reminders and web answers

Tools are things Kindly can do without opening an app. Each is off until you switch it on
under **Settings → Tools**, and switching one on asks for your fingerprint or PIN.

**Notifications.** "What did I miss?", "Any message from Sam?", "Reply to Sam that I'm on my
way."

1. Set Notifications to **Look only** (read) or **Look and act** (also reply and clear).
2. Tap **Give notification access** and switch Kindly on in Android's list.
3. If Android says the setting is restricted for your security: tap **Open Kindly's App info**,
   tap the three dots at the top right, choose **Allow restricted settings**, then go back and
   do step 2 again. This is the same step as for the accessibility switch.

Kindly reads notifications only from apps on your allowed list, and never from banking or
payment apps. A reply always asks you first. Without notification access, Kindly has to open
each app and read its screen, which is slow.

**Reminders and notes.** "Remind me at 6 to call the bank", "Note that the plumber comes
Tuesday", "What are my reminders?" They are kept inside Kindly, encrypted on your phone.

- The first time you open this card, allow notifications, or a reminder cannot tell you it is
  due. If the card also says reminders may arrive late, tap **Allow** beside it.
- A due reminder shows a notification with **Done** and **In 10 minutes**, and is said aloud,
  also on a locked phone.
- The card lists your reminders and notes, each with a delete button.

**Web answers.** "What's the weather tomorrow?", "Is the pharmacy on MG Road open?" Kindly
searches, reads a page and answers with the names of the sites, without opening the browser.
Search works with no key. For steadier results you can add your own Brave Search key in the
card.

### Instant answers and the fast model

Some things need no model at all. With **Answer simple things at once** on (Settings, Tools),
Kindly answers these on the phone the moment you finish speaking: the time and date, sums and
percentages, the battery level, torch on and off, volume up and down, play, pause and next song,
and timers and alarms if your clock app is one of your allowed apps. Only when what you said is
exactly one of these; anything else goes to your model as before. Typed requests always go to
the model.

**Weather, straight from a weather service** (off until you turn it on) answers "what's the
weather in Delhi" from Open-Meteo in about a second. Only the place name you say is sent.

On the Model page you can name a **Fast model**. Plain questions about the world ("who won the
match", "why is the sky blue") start on it and come back sooner. It can only answer, ask you
something or search the web. The moment a request needs anything done in an app, your main
model takes over, and anything in a shopping app, anything that names one of your apps, and
anything about your own things never starts on the fast model at all.

## 12. Things that start by themselves

Under **Settings → Routines and triggers**:

**Routines** start a request at a set time on chosen days, such as reading your calendar each
morning. A routine runs only when the phone is unlocked.

**Triggers** start a request when a notification arrives: "When Mum messages on WhatsApp, read
it to me." Choose the app, optionally type the sender's name exactly as it shows in the
notification, and type what Kindly should do. Triggers need the Notifications tool switched on.

- "Sam" does not match "Sam Office". The words of the message are never used to decide.
- A task started by a trigger may read and speak. Anything that taps, types or sends asks you
  first, and only a tap on Allow counts.
- If the phone is locked, in a call or busy, nothing happens; the notification is still there.
- A trigger fires at most a few times an hour, so a burst of messages does not flood you.

## 13. Shopping, ordering and booking

Kindly can search your shopping, food, cab and travel apps, compare prices between two of them,
fill a cart and get a booking ready: "Which is cheaper for this, Amazon or Flipkart?", "Order
my usual from Domino's", "Flights to Mumbai on Friday".

- It notes the price, fees and total on each screen before leaving it, and reports only what it
  read.
- **It stops at the final button.** When everything is ready it tells you so, and you press
  Pay, Place order or Book now yourself. The Activity tab shows that step as "Handed back".
- It never types a card number, an expiry date, a CVV, a PIN or a one-time code.

A long errand is many steps. A stronger model does it better than a small fast one.

**Shopping without calling Kindly each time.** On an app's page in the Apps tab there is a
switch, **This is a shopping app**. It starts on for well-known shopping and food apps, and you
can turn it on for any other. While such an app is in front and "Keep the conversation going"
is on, Kindly listens for 20 seconds after each answer, for as long as you keep talking:

- "Scroll down", "scroll up" and "go back" happen at once.
- "Add it to cart" presses the Add to cart button of the product on screen.
- "Open the second one", "compare with the last one" and anything else is worked out as usual.
- Say "done", stay quiet for 20 seconds, leave the app or lock the phone, and it stops listening.

In every other app the wait stays at 5 seconds, twice in a row.

## 14. When something goes wrong

**"What did I miss?" is slow, or opens every app**

- Kindly cannot see your notifications. Follow the three steps under Notifications in
  [section 11](#11-tools-notifications-reminders-and-web-answers).

**A reminder did not arrive**

- Open Settings → Tools → Reminders and notes and tap **Allow** on any line asking for
  permission. A reminder set while that was missing is listed as "overdue".

**It opens the browser for a simple question**

- Switch on Web answers under Settings → Tools.

**It stops at the Pay button**

- That is by design. Kindly prepares, and you press the final button.

**Which build do I have?**

- The last line of the Settings list shows the version, and for a test build when it was built.

**It does not hear me, or hears the wrong words**

- Try another engine under Speech recognition. The phone's speech service works best on most
  phones.
- When Kindly makes the recording itself (with Whisper through a service, or with the voice
  check on), a **Last recording** card appears under Hands-free. It shows the words Kindly
  made of what you said, and lets you share the recording when reporting a problem.

**It stops listening before I finish**

- Open Settings → Voice and speech and choose **Patient** under "How long Kindly waits while you
  speak". Normal gives long requests more room than before; Patient waits longer still, and
  listens on after most requests so you can stop and think. Quick keeps the short pause.
- A request can run for up to a minute (45 seconds if said in one breath after "Kindly"). If you
  are still speaking at that point Kindly tells you where it stopped and acts on what it heard;
  say the rest when it asks "Anything else?".
- Answers to a yes-or-no question always end quickly, whatever the setting.

**It says "That didn't sound like my owner"**

- The voice check turned you away. Say a full sentence, speak closer to the phone, or set the
  check to Relaxed. You can record your voice again with "Record again".

**It does not accept my "yes"**

- Tap Allow. With the voice check on, say "yes, go ahead".

**It opens an app and then does nothing**

- Check whether dry run is still on under Settings → Safety.
- Check the app's level in the Apps tab. "Look only" cannot tap or type.
- Open the Session or the Activity tab. Each step shows what happened and why it stopped.

**The Accessibility switch is greyed out**

- See step 1 of [First setup](#2-first-setup).

**"Test connection" fails**

- Check the key was pasted completely and the model name is spelled as your provider lists it.

**It is slow**

- Each step waits for the model. Choose a faster model, or switch on shortcuts for apps that
  have them.

**Something else**

- Open an issue at
  [github.com/GulshanArora7/kindly-app/issues](https://github.com/GulshanArora7/kindly-app/issues).
  Say what you asked, what happened, and which phone and Android version you use. Do not
  include passwords, keys or private messages.

To remove Kindly completely, uninstall it. Everything it stored is inside the app and goes
with it.
