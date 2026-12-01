# Privacy Policy: Notify to Quest

*Last updated: [DATE]*

This policy covers the **Notify to Quest** Android app ("the app") and its companion headset app, published by
**[YOUR NAME / BUSINESS NAME]** ("we"). Contact: **[SUPPORT EMAIL]**.

## The short version

* The app shows your phone's notifications in your own Meta Quest headset and lets you reply to texts from it.
* Notifications go **directly from your phone to your headset over your Wi-Fi network, encrypted**. We run no
  servers, there are no accounts, and **we never receive your notifications, messages or contacts**.
* Optional **cloud AI** reply suggestions send recent messages of a conversation to an AI provider **you** choose,
  using **your own** API key. It's off unless you turn it on.
* No ads, no analytics, no tracking.

## What the app accesses and why

| Data | Why | Where it goes |
|---|---|---|
| Notification content (app name, title, text, message text, sender names, app icons) | To show it in your headset | Only to the headset you paired, over your local network, encrypted with AES-256-GCM using a key derived from a pairing code known only to your two devices |
| Text replies you send from the headset | To send them through your messaging app | From the headset to your phone (encrypted, local network), then your messaging app sends them as usual |
| Recent messages of a text conversation (up to 15), only if you turn on Cloud AI | To write suggested replies and polish dictated drafts | To the AI provider you selected (for example Anthropic or another OpenAI-compatible service), over HTTPS |
| Your AI provider API key, if you enter one | To call that provider for you | Stored on your phone, encrypted with the Android Keystore. Sent only to that provider |
| App settings, the list of apps that have posted notifications, their names and icons | To run the app and show the Apps list | Stored only on your phone (or headset) |

The app can't read notifications until you grant "Notification access" in Android settings, after an in-app
explanation. You can revoke it at any time in Android settings.

## On-device AI

On supported phones, reply suggestions can be made by Gemini Nano, which runs entirely on your phone through
Android AICore. Messages used for on-device suggestions don't leave your phone.

## Cloud AI providers

When you turn on Cloud AI, you choose the provider and supply your own API key. Conversation snippets are sent to
that provider only:
* when a new text arrives while your headset is connected, or
* when you ask from the headset (new suggestions, a different tone, or polishing a draft).

We don't receive, store or see this data. The provider processes it under **its own privacy policy and terms**,
which you accepted when you created your API key. For example, Anthropic's privacy policy is at
https://www.anthropic.com/legal/privacy.

## What we collect

Nothing. We have no servers and receive no data from the app. If you email us (for support or to report an AI
suggestion), we receive what you choose to send, and use it only to answer you and improve the app.

## Data retention and deletion

* Notifications on the headset are kept in memory (up to 200) and are cleared when the app restarts or you clear
  the feed.
* Suggested replies are kept in memory only, so you can report one, and are discarded when the app closes.
* To delete everything, clear the apps' storage or uninstall them. Data held by a cloud AI provider is governed
  by that provider; contact them to request deletion.

## Children

The app isn't directed at children under 13 and doesn't knowingly process their data.

## Security

Traffic between your phone and headset is encrypted (AES-256-GCM) and authenticated with your pairing code.
Cloud AI requests use HTTPS. Your API key is encrypted with a non-exportable Android Keystore key.

## Changes

We'll post any changes here and update the date above.

## Contact

**[SUPPORT EMAIL]**
