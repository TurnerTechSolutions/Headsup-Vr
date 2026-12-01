# Google Play submission kit: phone app (Notify to Quest)

Everything below is a draft. Read it, fix the [BRACKETS], and make sure it matches what you ship.

---

## 1. Before you build

- [ ] **App ID:** `phone/build.gradle.kts` → `applicationId`. It can't change after the first upload. Consider your
      own, e.g. `com.yourname.vrnotify`. (Changing it later means a brand-new listing.)
- [ ] **Name:** "Notify to Quest" uses Meta's *Quest* trademark. Play can remove apps whose name suggests an official
      connection (Impersonation / IP policy). Safer: an original name, and "works with Meta Quest headsets" in the
      description. The name appears in `phone/src/main/AndroidManifest.xml` (`android:label`) and `MainActivity.kt`.
- [ ] `phone/src/main/java/.../AppConfig.kt`: set `SUPPORT_EMAIL` and `PRIVACY_POLICY_URL`.
- [ ] Host `store/PRIVACY_POLICY.md` as a public web page (GitHub Pages, Google Sites, your website…) and use that URL
      both in `AppConfig.kt` and in Play Console.
- [ ] Replace the launcher icon (`phone/src/main/res/mipmap-anydpi-v26`, `drawable`) with your own artwork.
      Android Studio: right-click `res` → *New → Image Asset*.
- [ ] `versionCode` goes up by at least 1 for every upload.

## 2. Create the upload key (one time)

1. Android Studio → **Build → Generate Signed App Bundle or APK → Android App Bundle → Create new…**
2. Save the keystore **outside** the project or as `upload-keystore.jks` in the project root (it's git-ignored).
3. Optional: copy `keystore.properties.example` to `keystore.properties` and fill it in. Then
   `./gradlew :phone:bundleRelease` signs automatically.
4. **Back up the keystore file and passwords** somewhere safe (password manager + an offline copy).
   With Play App Signing, Google holds the real app-signing key, and a lost upload key can be reset through support.

## 3. Build and test the release

1. **Build → Generate Signed App Bundle** → module `phone` → `release`. Output:
   `phone/build/outputs/bundle/release/phone-release.aab`.
2. Test the **release** build before uploading, because code shrinking (R8) is on. Easiest: in Play Console upload
   it to **Internal testing**, install it from Play on your Fold6, then check pairing, the test notification, a real text,
   a reply from the headset, the Cloud AI test button, and the VR session screen.
3. **16 KB page size check:** Build → Analyze APK… on the bundle/APK and check `lib/` folders (if any) say 16 KB
   aligned. This app has no native code of its own.

## 4. Play Console answers

### App content → Privacy policy
Your hosted URL.

### App content → Data safety (draft answers)

How Google defines it: "collect" = your app sends data off the device. Data that is **end-to-end encrypted** so only the
sender and recipient can read it doesn't need to be disclosed. Transfers the user starts after a prominent disclosure and
consent are not "sharing".

| Question | Answer | Why |
|---|---|---|
| Does your app collect or share any of the required user data types? | **Yes** | Only because of the optional Cloud AI |
| Is all user data encrypted in transit? | **Yes** | LAN traffic is AES-GCM; Cloud AI is HTTPS |
| Can users request data deletion? | Select the option that fits. You hold no data, so explain in the policy that deleting the app's data or uninstalling removes everything, and AI-provider data is deleted through the provider |

Data types to declare (collected, **not** shared):

| Data type | Collected? | Optional? | Processed ephemerally? | Purpose |
|---|---|---|---|---|
| Messages → SMS or MMS | Yes | Yes (only with Cloud AI on) | Yes (we don't store it) | App functionality |
| Messages → Other in-app messages | Yes, if "Other chat apps too" is used with Cloud AI | Yes | Yes | App functionality |
| Personal info → Name (contact names in the thread) | Yes | Yes | Yes | App functionality |

Not declared: notification content sent to the user's own headset (end-to-end encrypted with the pairing key; only the
two devices can read it); on-device Gemini Nano processing (never leaves the phone); API key (only sent to the provider
the user chose, as their credential). *This is a reasonable reading of Google's rules, not legal advice. If in doubt,
declaring more is safer than declaring less.*

### App content → App access
"All functionality requires a paired Meta Quest headset running the free companion app, which is distributed outside
Google Play (SideQuest: [LINK]). A demo video showing setup, notifications in the headset and replying to a text is
here: [UNLISTED YOUTUBE LINK]. No login is required."

### App content → other forms
- **Ads:** No ads.
- **Target audience:** 18+ (or 13+). Not designed for children.
- **Content rating questionnaire:** Utility. No user-generated content shared with others; AI suggestions are private
  to the user and can be reported (Text replies & AI → *Report an AI suggestion*).
- **Sensitive permissions:** the app no longer requests `QUERY_ALL_PACKAGES` or the battery-optimization exemption,
  so no declaration forms should appear. Notification access is granted by the user in system settings, after the
  in-app disclosure.

### Store listing (draft)

**Short description (80 chars max):**
> See your phone's notifications in your VR headset, and reply to texts.

**Full description:**
> See your Android notifications inside your Meta Quest headset, without taking it off.
>
> • Notifications appear in a headset panel, and as floating pop-ups even while you play*
> • Reply to texts from Google Messages and other texting apps right from the headset
> • Smart reply suggestions: from your phone, on-device AI (Gemini Nano on supported phones), or cloud AI with your own API key
> • Dictate a reply and let AI polish it
> • Private by design: notifications go straight from your phone to your headset over your Wi-Fi, encrypted. No account, no servers, no ads.
>
> Requires the free headset app ([NAME] on SideQuest) and a Meta Quest headset on the same Wi-Fi.
> *Floating pop-ups during games depend on your headset software version.
>
> Meta Quest is a trademark of Meta Platforms, Inc. This app is not affiliated with or endorsed by Meta.

**Graphics:** 512×512 icon, 1024×500 feature graphic, 2–8 phone screenshots (the Fold6's inner screen also works for
the 7-inch tablet slot). Headset screenshots (Quest: hold Meta button + trigger) make the listing much clearer.

### Personal developer accounts
If your account is a personal account created after Nov 2023, Google requires a **closed test with at least 12 testers
for 14 days** before you can publish to production. Plan for that.
