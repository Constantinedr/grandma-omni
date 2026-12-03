# Omni

Omni is a small Android app made for one person: Grandma. Everything is in Greek,
the text is big, the buttons are big, and the colours are high-contrast.

The home screen greets her ("Καλημέρα!" / "Καλησπέρα!"), shows today's date, and has one large
tile per feature:

- **Φάρμακα** (Medications): a list of her medicines to show the doctor.
- **Προστασία κλήσεων** (Call protection): blocks known nuisance and scam numbers.
- **Σταθερό τηλέφωνο** (Landline): who called the landline, and a red warning on the mobile right
  after a call from a scam number.

## Features

### Call protection

Omni rejects calls from unwanted numbers automatically (Android 10+). Hidden numbers are never
blocked, and blocked calls still appear in the phone's call log. The screen shows the most
recently blocked calls, each with **Έλεγχος** (open the number's page in the browser) and
**Ξεμπλοκάρισμα** (unblock).

Numbers come from four places:

1. **[`blocklist/blocklist.txt`](blocklist/blocklist.txt)** in this repo, built into the app
   (see [Editing the blocklist](#editing-the-blocklist)).
2. **Your own online copy** of such a file (an `https://` link under "Ρυθμίσεις για
   προχωρημένους"), refreshed daily.
3. **"Αυτόματες λίστες από το internet"**: once a day Omni reads two list pages, the
   [white-pages.gr](https://www.white-pages.gr/) home page and
   [poiosmekalese.gr's recent reviews](https://poiosmekalese.gr/phone/recent). The numbers it
   collects stay on the phone.
   - Rating-based lists (poiosmekalese.gr bad reviews; white-pages.gr "Επικίνδυνοι",
     "Ενοχλητικοί" and recent bad ratings) block a number once it has at least **N bad reviews**
     (N adjustable 1–5, default 2) and more bad than good reviews (white-pages.gr's recent good
     ratings, "Χρήσιμος"/"Ασφαλής", are recorded too).
   - white-pages.gr "Οι πιο περιζήτητοι", "Πρόσφατα προστέθηκαν" and "Πρόσφατα αναζητήθηκαν" list
     numbers people *searched for*, not reviews. Omni checks each of them on its own white-pages.gr
     page (`/arithmos/<number>`) and blocks it only if that page shows at least N bad reviews and
     more bad than good ones. The checks are deliberately slow: at most 80 pages a day, 8–15 s
     apart, in batches of 20 every ~10 minutes; a number is checked again only if it reappears
     in a list more than 30 days after its last check, and never once it is known to be bad.
     If the site refuses or asks for a CAPTCHA (HTTP 403/429/503), the checks pause for 7 days.
     The lists are on by default; each has its own switch.
4. **Numbers blocked by hand** in the app.

Anything on the **"Ποτέ μπλοκάρισμα"** (never block) list is never blocked, whatever the source.
Put the doctor's, the pharmacy's and the family's numbers there. "Ξεμπλοκάρισμα" on a wrongly
blocked call adds that number to it.

### Landline warnings

Grandma's landline is Cosmote internet telephony through the **Speedport Plus** router. Cosmote
locks the router's phone settings, so the landline cannot be blocked: it always rings. What the
router does offer, behind its admin password, is its call log (`/data/PhoneCalls.json`: the last
100 missed, answered and dialled calls, with the caller's number). It adds a call only when the call
**ends** (tested: about 2 seconds after the caller hung up), so Omni can warn right after a call,
not while it rings.

While the phone is on Wi-Fi, a foreground service ("Το Omni προσέχει το σταθερό") reads that log
every 10 seconds. For each new incoming call from a number Omni would block on the mobile (same
lists, same "Ποτέ μπλοκάρισμα"), it shows a red full-screen warning: after a missed call «Μην
καλέσετε πίσω», after an answered one «Μη δώσετε χρήματα ή κωδικούς». Calls older than two hours
(e.g. from before the phone came home) give no warning.

The **Σταθερό τηλέφωνο** screen lists the recent incoming landline calls, highlights scam numbers,
and has **Έλεγχος** (white-pages.gr page) and **Μπλοκάρισμα** (adds it to the mobile's blocklist,
which also makes it raise landline warnings).

Details and limits:
- Omni sends the password only after `192.168.1.1` has identified itself as a "Speedport", only over
  Wi-Fi, and only reads; it changes no router setting. Plain `http` is allowed for 192.168.1.1 only
  (`res/xml/network_security_config.xml`).
- To keep checking with the screen off, the service holds a wake lock and needs Omni exempted from
  battery optimisation. That costs some battery.
- A wrong password pauses checks for 30 minutes, so the router does not lock the login.
- A Cosmote firmware update could change or lock the call-log page; the screen would then show an
  error instead of "Ενεργές".

### Meds list

A monthly prescription helper ("Φάρμακα"). Add each medicine once (type the name, press
"Προσθήκη"). Each month, tap a medicine's card (or its big "+") to add it to the request; "−"
lowers the quantity. Selected medicines are highlighted. At the bottom the app writes the message
for the doctor: an editable greeting, one line per medicine like `- Depon x2`, then an optional
closing line (e.g. Grandma's name). Fix the text if needed, then press **Αντιγραφή** to copy it or
**Αποστολή** to send it by Viber, SMS or email. Quantities are kept until you press "Μηδενισμός
ποσοτήτων". Renaming, deleting and reordering are behind "Επεξεργασία λίστας" so nothing is deleted
by accident.

## Installing on Grandma's phone

1. On the phone (or on a PC, then copy the file to the phone), open this repository on GitHub,
   go to **Releases** and open **latest** ("Τελευταία έκδοση"). Download `omni.apk`.
   Direct link: <https://github.com/Constantinedr/grandma-omni/releases/latest>
2. Open the downloaded `omni.apk`. Android will ask to allow **"Install unknown apps"** for the
   browser or file manager you used. Allow it, go back, and tap **Install**.
3. Open **Omni** from the home screen (red icon with a white heart).

### Updating

At the bottom of Omni's home screen, under **Ενημέρωση εφαρμογής**, press **Έλεγχος για
ενημέρωση**. If a newer build exists, Omni downloads it and opens Android's installer: press
**Ενημέρωση** there. The first time, Android asks for permission ("Install unknown apps") for
Omni: press **Άδεια**, turn it on, and press Back.

Behind the button, Omni reads `version.txt` from **Releases → latest** and compares its
`versionCode` with the installed one. Before opening the installer it checks that the downloaded
APK is Omni, is newer, and is signed with the same key.

Without the button (or on versions before it existed): download the newest `omni.apk` from
**Releases → latest** and install it the same way as the first time.

Either way the update installs **over** the old version and **keeps all her data** (for example
her medication list).

That works because every published build is signed with the same key (see [Signing](#signing)). Do **not** uninstall Omni before updating: uninstalling deletes its data.

## Enabling call protection

Needs **Android 10 or newer**.

1. Open Omni and tap **Προστασία κλήσεων**.
2. Tap **Ενεργοποίηση**.
3. Android asks which app to use as the **"Caller ID & spam app"**. Choose **Omni**.

From then on, calls from numbers on the blocklist are rejected automatically.

## Setting up landline warnings

On Grandma's phone, at home, on the home Wi-Fi:

1. Open Omni and tap **Σταθερό τηλέφωνο**.
2. Under **Κωδικός router**, type the `password` from the sticker under the Cosmote router and
   press **Αποθήκευση και δοκιμή**. It should say "Ενεργές: το router απαντά" and the recent
   landline calls appear.
3. Turn on **Προειδοποιήσεις για το σταθερό**. Allow notifications when Android asks.
4. Press each red setup button that appears until none is left: **Να λειτουργεί πάντα** (answer
   "Allow"), and on Android 14+ **Άδεια πλήρους οθόνης** if shown (turn it on, press Back).
5. On Samsung phones also open Settings → Apps → Omni → Battery and make sure it is
   **Unrestricted** (Χωρίς περιορισμούς), and that Omni is not in "Sleeping apps".

To test: block your own mobile number in Omni (Προστασία κλήσεων → Μπλοκάρισμα αριθμού, or
**Μπλοκάρισμα** on your call in the landline list), lock grandma's phone, call the landline, hang up
after a few rings. Within about 15 seconds her phone should show the red warning. Then remove your
number again (Προστασία κλήσεων → Αριθμοί που μπλοκάρατε εσείς → Αφαίρεση).

## Editing the blocklist

The blocklist lives in [`blocklist/blocklist.txt`](blocklist/blocklist.txt) and is built into the
app (it is packaged as the app asset `blocklist.txt`).

- One phone number per line, in any format (`6941234567`, `+30 694 123 4567`, `0030…`).
- `#` starts a comment (a whole line or the end of a line).
- A trailing `*` blocks a whole prefix range: `2101234*` blocks every number that starts with
  `2101234`.

Commit and push the change to `main`. GitHub Actions builds a new APK and replaces the
**latest** release, then install the update on the phone as described above.

## How builds work (CI)

`.github/workflows/android.yml` runs on every push to `main`, on pull requests, and manually
(**Actions → Android CI → Run workflow**). It:

1. validates the Gradle wrapper,
2. runs the unit tests and builds the debug APK (`./gradlew testDebugUnitTest assembleDebug`),
3. uploads `omni.apk` as a build artifact named `omni-apk` (and the test reports if something fails),
4. on pushes to `main` only, deletes the old GitHub Release tagged `latest` and creates a new one
   with the fresh `omni.apk` and `version.txt` (`versionCode=<run number>`, read by the in-app
   update button).

## Building locally

1. Install [Android Studio](https://developer.android.com/studio) (it includes the Android SDK
   and a suitable JDK).
2. **File → Open** and choose this folder. Let Gradle sync.
3. Run the `app` configuration on a phone or emulator, or build from a terminal:

   ```sh
   ./gradlew testDebugUnitTest assembleDebug     # Windows: gradlew.bat ...
   ```

   The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Toolchain: Gradle 8.11.1 (wrapper), Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Jetpack Compose
(BOM 2024.12.01), compileSdk/targetSdk 35, minSdk 26 (Android 8.0), Java 17.

## Signing

Android only installs an update over an existing app when both are signed with the same key.
If CI used a fresh random debug key on every run, each new APK would refuse to install over the
previous one, and the only way forward would be to uninstall first, which wipes Grandma's saved
data. So every published build is signed with one fixed key (alias `omni`).

The key is **not in this repository** (`*.keystore` is git-ignored):

- **CI** restores it from the repository secret `OMNI_KEYSTORE_B64` (the base64 of the keystore
  file). A push to `main` without that secret fails instead of publishing a wrongly signed APK.
- **Locally** it lives at `app/omni-debug.keystore`. Without that file, local builds fall back to
  the standard Android debug key: fine for trying things, but they can't update the copy
  installed on Grandma's phone.

Keep a backup of the keystore (GitHub secrets can't be read back). If it is ever lost or
replaced, the next update needs an uninstall, and that deletes the app's data.

## Project layout

```
.github/workflows/android.yml   CI: tests, APK build, "latest" release
blocklist/blocklist.txt         numbers to block (packaged as asset blocklist.txt)
app/
  build.gradle.kts              app module build script (signing, assets, dependencies)
  omni-debug.keystore           signing key, local only, not in git (see Signing)
  src/main/
    AndroidManifest.xml
    java/com/grandma/omni/
      OmniApp.kt                Application: initialises the features at startup
      MainActivity.kt           navigation (Home / Meds / Calls / Landline) and the home screen
      ui/Components.kt          OmniScaffold (top bar + big "Πίσω" button), BigButton
      ui/theme/                 OmniTheme: high-contrast colours, large typography
      calls/                    call protection feature (CallScreeningService, blocklist)
      calls/web/                daily read of the two review sites' pages
      landline/                 landline warnings: router call log, service, red warning screen
      meds/                     medication list feature
      update/                   "Ενημέρωση εφαρμογής": update check, download, installer
    res/                        strings (Greek), theme, launcher icon, FileProvider paths,
                                network security config (plain http to the router only)
  src/test/                     unit tests
gradle/wrapper/                 Gradle wrapper (8.11.1)
```
