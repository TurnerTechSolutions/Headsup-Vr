# Quest Notify

See your Android phone's notifications inside a Meta Quest 3 / 3S.

Two small apps, one Android Studio project:

| Module   | Runs on   | What it does |
|----------|-----------|--------------|
| `phone`  | Android phone (8.0+) | Reads notifications (with your permission), encrypts them, and sends them over Wi-Fi |
| `quest`  | Quest 3 / 3S | Receives them in the background and shows a feed panel, plus optional pop-up alerts |
| `shared` | both      | Pairing code, AES-256-GCM encryption, message format |

No account and no server in the middle. Notifications travel only over your home network, encrypted
with a key derived from a 16-character pairing code that only your two devices know. The only optional
outside service is the cloud AI for reply suggestions, which is off until you add your own API key.

```
 Phone                                         Quest
 ┌───────────────────────────┐   Wi-Fi (LAN)   ┌──────────────────────────────┐
 │ NotificationListenerService│ ─────────────▶ │ ReceiverService (foreground) │
 │   → filter / dedupe        │  TCP :47820    │   → decrypt → FeedStore      │
 │   → QuestLink (AES-GCM)    │  found via mDNS│   → feed panel + pop-ups     │
 └───────────────────────────┘                 └──────────────────────────────┘
```

---

## What you need

* **Android Studio** (any recent version), on Windows, macOS or Linux
* **Quest in Developer Mode.** One-time setup:
  1. Create or verify a free developer account at <https://developers.meta.com/horizon/> (you'll be asked to create an "organization"; any name works).
  2. In the **Meta Horizon** app on your phone: *Devices → your headset → Headset settings → Developer mode → On*.
  3. Restart the headset.
* A **USB-C cable** for the headset (and one for your phone)
* The phone and the Quest on the **same Wi-Fi network**

## Build & install

1. Unzip, then in Android Studio choose **File → Open** and pick the `QuestNotify` folder.
   Let Gradle sync finish. The first sync downloads the build tools and takes a few minutes. If Studio offers
   to upgrade the Android Gradle Plugin, it's fine to accept.
2. **Quest app:** plug the headset into your computer, put it on, and accept **Allow USB debugging**
   (tick "Always allow"). In Studio's toolbar select the **quest** run configuration and the headset as the
   device, then press **Run ▶**.
3. **Phone app:** turn on USB debugging on the phone (*Settings → About phone →* tap *Build number* 7 times,
   then *Developer options → USB debugging*). Plug it in, select the **phone** run configuration and your
   phone, then press **Run ▶**.

> Prefer APK files? **Build → Build App Bundle(s) / APK(s) → Build APK(s)** makes
> `quest/build/outputs/apk/debug/quest-debug.apk` and `phone/build/outputs/apk/debug/phone-debug.apk`.
> Install the Quest one with `adb install quest-debug.apk` or SideQuest.

## First-time setup

**On the Quest**

1. Open **Library → Unknown Sources → Quest Notify**.
2. Allow notifications when asked. This enables the pop-up alerts.
3. Leave the panel open the first time. It shows the **pairing code** and the headset's **IP address**.

**On the phone** (open *HeadsUp Vr*)

1. **Allow notification access**, then switch on *HeadsUp Vr* in the list.
   *If the switch is greyed out* (Android 13+ when installed from an APK file): App info → ⋮ → **Allow
   restricted settings**, then try again. Installing from Android Studio usually avoids this.
2. **Allow background use.** Tap *App info* → *Battery* → **Unrestricted** (or *Battery settings* → *Don't optimize*).
   Without it, Android can hold notifications for many minutes when the phone is idle on a desk (Doze mode).
3. Type the **pairing code** from the headset → **Save & connect**. The status turns green: *Connected*.
4. Tap **Send a test notification**. It should appear on the Quest within a second.
5. Optional: under **Apps**, switch off any app you don't want in VR.

After that, it just runs. The receiver keeps going in the background on the Quest (and starts again when
the headset boots), and the phone reconnects on its own after either device sleeps.

## Using it

* **Feed panel:** open Quest Notify from your library and pin it beside you in Home or in passthrough.
  Newest notifications are on top. **Long-press** one to dismiss it. **Clear feed** empties the list.
  Dismissing a notification on the phone removes it from the feed too.
* **Texts:** tap a text conversation in the feed to open it and reply (see *Replying to texts* below).
* **New code:** on the Pairing tab. Creates a new pairing code and disconnects every phone until it's entered again.

## Phone app 1.3: Google Play ready

The headset app is unchanged (still 1.2) and works with phone 1.3.

* **Targets Android 16 (API 36)**, as Google Play requires. Screens now draw edge to edge with proper spacing for
  the status bar, navigation bar, camera cutout and keyboard.
* **No restricted permissions:**
  * `QUERY_ALL_PACKAGES` is gone. App names and icons now come from the notifications themselves (`AppInfo.kt`).
  * The battery-exemption pop-up is replaced by buttons that open App info / battery settings, so you can choose
    *Unrestricted* yourself.
* **Disclosures:** a screen explaining what's read and where it goes appears before notification access, and another
  appears before Cloud AI is first switched on.
* **Report an AI suggestion** (Text replies & AI) emails a bad suggestion to you. Google Play requires this for
  AI-generated content.
* **About** card with privacy policy and support links (set them in `AppConfig.kt`).
* **Release build:** code shrinking on, debug/info logs stripped, and optional automatic signing from
  `keystore.properties` (see `keystore.properties.example`; the real file and keystores are git-ignored).
* `store/PLAY_STORE.md`: step-by-step checklist, Data safety answers, review notes and a listing draft.
  `store/PRIVACY_POLICY.md`: privacy policy draft to host.

## What's new in 1.2: replying to texts

Text conversations from **Google Messages** (or Samsung Messages, or whatever your default texting app is)
now come through as a thread you can answer from the headset. The reply goes out from your own number
through your normal messaging app, the same way a smartwatch reply does.

**On the headset**

* **Pop-up reply buttons:** a text pop-up shows three suggested replies. Tap one to send it immediately;
  the card shows *✓ Sent*. **Open in panel →** opens the full conversation. (Switch the buttons off under
  *Pop-ups → Reply buttons on texts*.)
* **Conversation screen** (tap a text in the feed): message bubbles; suggested replies with a
  **Casual / Polite / Funny** switch and **↻** for fresh ideas; your **saved replies** (*+ Save typed
  text* adds one, long-press removes one); a reply box with **🎤 dictation**; and **✦ Polish with AI**, which
  turns "tell him eight works book it" into "8 works, book it!" and lets you pick **Send what I said** or
  **Send polished**. Tapping a suggestion here puts it in the reply box so you can edit it before **Send**.

**Where suggestions come from** (set up in the phone app → *Text replies & AI*)

| Engine | Works on | Cost | Privacy |
|---|---|---|---|
| Phone smart replies | Any phone | Free | Stays on the phone. Short, generic ("Sounds good!") |
| **Cloud AI** | Any phone | Your own API key, pay per use | Last 15 messages of that conversation go to the provider you pick |
| **On-device AI (Gemini Nano)** | Supported phones only, e.g. Pixel 9+, Galaxy S25 / Z Fold7 / Z Flip7 and newer | Free | Stays on the phone |

The app picks the best one that's ready and falls back automatically if one fails: on-device first (or
cloud first if you switch on *Prefer cloud*), then cloud, then phone smart replies.

**Cloud AI setup**

1. Phone app → *Text replies & AI* → switch on **Use cloud AI**.
2. Pick **Claude** and paste an API key from the Claude Console (<https://platform.claude.com>). The model
   defaults to `claude-haiku-5-5`, Anthropic's fastest and cheapest model, which is plenty for this.
   Each suggestion costs a small fraction of a cent.
   *Or* pick **OpenAI-compatible** for any service with a `/chat/completions` endpoint (OpenAI, OpenRouter,
   a local server, …): enter its API address, model name and key.
3. Tap **Save & test**. You should see three sample replies for "Dinner at 7 or 8?".

The key is encrypted with your phone's Android Keystore and never leaves the phone except to the provider.
Cloud requests only happen when a new text arrives **while the headset is connected**, or when you ask from
the headset (tone switch, ↻, Polish).

**On-device AI (Gemini Nano)**

* The phone app shows whether your phone supports it. If it says *needs a one-time download*, tap
  **Download model**.
* **Important Android rule:** apps may only use Gemini Nano while the app is **on screen**; it's blocked in
  the background. So when you're in VR, tap **Open VR session screen** in the phone app and leave it open.
  It's a dim, always-on black screen (put the phone on a charger). When it's closed, cloud AI or smart replies
  are used instead.
* A Galaxy **Z Fold6** isn't on Google's supported list, so on that phone use cloud AI.

**Good to know**

* Only your texting apps get reply buttons. To include WhatsApp, Signal, Telegram and others that support
  notification replies, switch on *Other chat apps too*.
* Notifications only contain recent messages, so the thread shows what's in the notification plus anything
  received while it stayed open. It isn't your full message history.
* When you read or dismiss a conversation on the phone, Google Messages clears the notification and the
  headset can no longer reply to it. The conversation screen tells you when that happens.
* *How you text* (phone app) helps AI sound like you, e.g. "short, lowercase, no emoji".
* Both apps need updating to 1.2 for replies. A 1.1 headset still receives notifications from a 1.2 phone, and vice versa.

**Build note for 1.2:** the Gemini Nano library needs a newer toolchain, so the project now uses Android Gradle
Plugin 8.9.1, Kotlin 2.3.0, Gradle 8.11.1, and compileSdk 36 for the phone app. On first sync Android Studio
downloads these. If it asks to install *Android SDK Platform 36*, accept. If your Android Studio is too old for
AGP 8.9, update it (Help → Check for Updates).

## What's new in 1.1

**Headset panel tabs**

| Tab | What's there |
|---|---|
| Feed | Notifications, newest first, with filter chips per app. Tap to expand, long-press to dismiss, **Clear all** |
| Pop-ups | Test buttons, floating pop-up on/off, position (9 spots), how long pop-ups stay up, how many stack, chime, read-aloud, volume, headset notification |
| Appearance | Live preview, theme (Midnight, Black, Slate, Light), accent colour, text size, pop-up width, background opacity, corner roundness, message lines, what to show, compact feed |
| Pairing | Pairing code, new code, connected phones, headset IP address |

The phone app has a new card layout with a setup checklist, and it follows your phone's light/dark setting.

## Bluetooth (no shared Wi-Fi needed)

When the phone and headset aren't on the same Wi-Fi (travel, hotel or guest networks that block devices from
seeing each other), the phone can connect to the headset over Bluetooth. It uses the same encrypted messages as
over Wi-Fi, keyed by the pairing code.

1. **Headset:** open HeadsUp Vr and allow *Nearby devices / Bluetooth* when asked. On the **Pairing** tab, the
   *Bluetooth* card should say *Ready for phones*. Tap **Make headset visible for pairing**.
2. **Phone:** in Android's Bluetooth settings, pair with the headset (it shows up under its Bluetooth name,
   which the Pairing tab lists). Accept the pairing prompt on both devices.
3. **Phone app → Connection:** leave it on **Automatic** (tries Wi-Fi first, then Bluetooth), or pick
   **Bluetooth only**. Tap **Allow Bluetooth** if asked. If the headset isn't picked up automatically, use
   **Choose headset**.

The status shows *Connected to … over Bluetooth*. In *Automatic*, a Bluetooth connection stays up until it drops;
the next connection tries Wi-Fi first again. Bluetooth range is about 10 m and is a little slower, but notifications
are small, so you won't notice.

## Pop-ups while you're in a game

Horizon OS doesn't give sideloaded apps a supported way to draw on top of full-screen VR games.
Quest Notify gives you three alert methods. Turn on any combination on the **Pop-ups** tab:

| Method | Home, passthrough, 2D apps | Inside a full-screen game |
|---|---|---|
| Floating pop-up card | Yes (needs a one-time permission, below) | Depends on your Horizon OS version. Test it |
| Chime + read aloud | Yes | Yes. Background audio keeps playing in games. If you hear nothing, turn on **Play as media audio** |
| Headset notification | In the notification list | Depends on your Horizon OS version |

**Test it:** on the Pop-ups tab, tap **Test in 20 s**, start a game, and wait. You'll see which methods reach you.

**Allow floating pop-ups (one time).** Tap **Grant permission** on the Pop-ups tab. If Horizon OS has no settings
screen for it (common), plug the headset into your computer and run:

```
adb shell appops set com.turnertechsolutions.headsupvr.quest SYSTEM_ALERT_WINDOW allow
```

Then reopen the Pop-ups tab; it should say *Allowed to display over other apps*. Reinstalling the app from
Android Studio keeps this permission; uninstalling clears it.

**Read aloud** uses the headset's text-to-speech engine. If the Pop-ups tab says there isn't one, use the chime.

## Troubleshooting

| Phone says | Fix |
|---|---|
| *Quest not reachable* | Open Quest Notify on the headset once. Check both devices are on the same Wi-Fi. If it still fails, type the IP shown on the Quest panel into the phone's "Quest IP address" field (auto-discovery is blocked on some routers). |
| *Wrong pairing code* | Re-type the code exactly as shown on the headset. It never uses 0, O, 1 or I. |
| *Connected*, but nothing arrives | Check that notification access is ✓, the app isn't switched off in the Apps list, and "Forward notifications" is on. Ongoing notifications (music, downloads) are skipped unless you enable them. |
| Notifications arrive late | Do step 2 (Allow background use) and set battery usage to *Unrestricted*. |
| No floating pop-up | Pop-ups tab: check it says *Allowed to display over other apps*. If not, run the adb command above. |
| No sound in games | Pop-ups tab: turn on **Play as media audio** and check the volume slider. |
| No reply buttons on texts | Both apps must be 1.2. Phone app: *Reply to texts from the headset* on. The texting app must offer a Reply action in its notification (Google Messages does). |
| Suggestions are generic | That's phone smart replies. Set up cloud AI, or open the VR session screen on a Gemini Nano phone. |
| Cloud test fails | Read the message under the Test button: a rejected key, an unknown model, or no credit on the account. |
| "Couldn't send" / conversation cleared | The notification was dismissed on the phone. Reply on the phone. |

To see logs: in Android Studio's **Logcat**, filter for `QuestLink`, `NotifListener`, `Conversations`, `Ai`,
`GeminiNano`, `ReceiverService` or `PhoneLink`.

## How it works (for tinkering)

* `phone/…/NotifListener.kt`: Android calls this for every notification. It skips group summaries, ongoing
  and muted apps, removes duplicate updates, and attaches the app name and a 72 px icon.
* `phone/…/QuestLink.kt`: one background thread. It finds the headset via mDNS (`_questnotify._tcp`) or the
  manual IP, connects, does a hello/welcome handshake, then streams queued messages. It pings every 20 s,
  and pings first after a quiet spell so a message is never written into a dead connection.
* `quest/…/ReceiverService.kt`: a foreground service with a TCP server on port 47820. It advertises over mDNS,
  decrypts frames, and drops any connection whose first frame fails to decrypt (wrong code).
* `quest/…/Config.kt`: every headset setting (themes, accents, sizes, alert options), saved to SharedPreferences.
* `quest/…/Cards.kt`: draws one notification card. It's used by the feed, the floating pop-up and the preview, so they always match.
* `quest/…/PopupOverlay.kt`: floating cards in a `TYPE_APPLICATION_OVERLAY` window. Handles stacking, timers and fade animations.
* `quest/…/Delivery.kt`: `Alerter` routes each notification to the methods you enabled; `Chime` synthesizes the sound; `Speaker` handles text-to-speech.
* `phone/…/Conversations.kt`: reads `MessagingStyle` messages and the notification's `RemoteInput` reply action;
  sends replies by filling that action in (like a watch); asks for suggestions once per incoming message.
* `phone/…/Ai.kt`: picks an engine, builds the prompts, calls Claude (Messages API) or an OpenAI-compatible
  API with `HttpURLConnection`, and parses the JSON answer.
* `phone/…/GeminiNano.kt`: on-device model via ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`).
* `phone/…/KeyVault.kt`: AES-GCM encryption of your API key with a non-exportable Android Keystore key.
* `phone/…/VrSessionActivity.kt`: the dim keep-awake screen that keeps the app in the foreground for Gemini Nano.
* `quest/…/PhoneLink.kt`: headset → phone messages (reply, polish, new suggestions) and their answers.
* `shared/…/Protocol.kt`: version 2 adds `suggest`, `reply`, `reply_result`, `polish`, `polished` and
  `suggest_req`, plus a `conv` thread inside `notif`.
* Bluetooth: the Quest's `ReceiverService` also runs an RFCOMM server (`Protocol.BT_UUID`). The phone's
  `QuestLink` connects to a bonded device with `createRfcommSocketToServiceRecord` and runs the same session code
  over the Bluetooth socket's streams.
* `shared/…/SecureChannel.kt`: `[length][12-byte nonce][AES-256-GCM ciphertext+tag]`. The key is
  `SHA-256("questnotify-v1:" + pairingCode)`. The code holds 80 random bits.

## Ideas for next steps

* **Answer / decline calls** from the headset, plus decline-with-a-text.
* **Persist the feed** to disk, or group it by app.
* **Immersive overlay:** a Unity/OpenXR version can show notifications inside your own VR app.
