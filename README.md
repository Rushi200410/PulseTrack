1. Commit and push your code changes
git add .
git commit -m "feat: describe your changes"
git push


2. Rebuild the APK
For Flutter (Hisab-kitab):
`flutter build apk --release`
For Native Kotlin (PulseTrack / News-Now):
`.\gradlew.bat :app:assembleDebug && copy /Y "app\build\outputs\apk\debug\app-debug.apk" "app-release.apk"`


3. Publish the new release tag (bump v1.0.0 → v1.0.1, v1.1.0, etc.)
For Flutter:
`gh release create v1.0.1 "build\app\outputs\flutter-apk\app-release.apk" --repo Rushi200410/Hisab-kitab --title "Hisab-kitab v1.0.1" --generate-notes`
For Native Kotlin:
`gh release create v1.0.1 "app-release.apk" --repo Rushi200410/PulseTrack --title "Pul`


Quick Shortcut for Small Fixes
If you don't want to change the tag number (v1.0.0) and just want to silently replace the existing APK inside v1.0.0, run:
`gh release upload v1.0.0 "build\app\outputs\flutter-apk\app-release.apk" --repo Rushi200410/Hisab-kitab --clobber`




# PulseTrack

Digital wellbeing and activity analytics for Android 13+ (built for Pixel 11). See [PRIVACY.md](PRIVACY.md).

**Status: this code has not been compiled or run yet.** Expect to fix some errors on the first build.

Commands are for the **VS Code terminal on Windows (PowerShell)**. On macOS/Linux use `./gradlew` instead of `.\gradlew.bat`.

## A. One-time setup

### 1. Install the tools

    winget install EclipseAdoptium.Temurin.17.JDK
    winget install Git.Git
    winget install GitHub.cli

Then, by hand:
- Android **Command line tools only**: https://developer.android.com/studio#command-line-tools-only
  Unzip so that this file exists: `C:\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat`
- Gradle 8.13: https://services.gradle.org/distributions/gradle-8.13-bin.zip
  Unzip to `C:\Gradle\gradle-8.13`

Close and reopen VS Code.

### 2. Point the terminal at the SDK

    [Environment]::SetEnvironmentVariable("ANDROID_HOME", "C:\Android\Sdk", "User")
    $env:ANDROID_HOME = "C:\Android\Sdk"
    & "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" "platform-tools" "platforms;android-36" "build-tools;35.0.0"
    & "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" --licenses
    $env:Path += ";$env:ANDROID_HOME\platform-tools"

To keep `adb` available later, add `C:\Android\Sdk\platform-tools` to your Path in Windows settings.

### 3. Create the Gradle wrapper (run inside the PulseTrack folder)

    C:\Gradle\gradle-8.13\bin\gradle.bat wrapper --gradle-version 8.13

## B. Compile and test

    .\gradlew.bat assembleDebug          # compile; APK in app\build\outputs\apk\debug\
    .\gradlew.bat testDebugUnitTest      # unit tests
    .\gradlew.bat lintDebug              # Android code checks
    .\gradlew.bat clean                  # if a build behaves strangely

For a failed build, send me the first lines starting with `e:`.

## C. Run on the Pixel 11
On the phone: Settings > About phone > tap **Build number** 7 times, then Developer options > **USB debugging**.

    adb devices                          # accept the prompt on the phone
    .\gradlew.bat installDebug
    adb shell am start -n com.pulsetrack.app/.MainActivity
    adb logcat -s PulseTrack AndroidRuntime   # errors and crashes

## D. Upload to GitHub
The repository must be **public** if other people should download the app.

    gh auth login
    git init
    git add .
    git commit -m "Initial PulseTrack app"
    git branch -M main
    gh repo create PulseTrack --public --source=. --push

Every push to `main` now tests and builds on GitHub (see the **Actions** tab, or run `gh run watch`).

Later changes:

    git add .
    git commit -m "Describe the change"
    git push

## E. Release an installable APK

### 1. Create your signing key (once)

    keytool -genkeypair -v -keystore "$HOME\pulsetrack-release.jks" -alias pulsetrack -keyalg RSA -keysize 2048 -validity 10000
    [Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\pulsetrack-release.jks")) | gh secret set KEYSTORE_BASE64
    gh secret set KEYSTORE_PASSWORD      # type the same password you gave keytool

**Back up the .jks file and password.** Without them you cannot ship updates. Never commit them.

### 2. Publish a version (after you have tested it)

    git tag v1.0.0
    git push origin v1.0.0
    gh run watch

Use a higher number each time (v1.0.1, v1.1.0).

### 3. Share the link
Replace `YOUR_USERNAME`:

    https://github.com/YOUR_USERNAME/PulseTrack/releases/latest/download/PulseTrack.apk

### What people do to install it
1. Open the link on the phone, then open the downloaded APK.
2. Allow installs from that browser when asked.
3. For accessibility: tap the greyed switch once, then Settings > Apps > PulseTrack > ⋮ > **Allow restricted settings**.

If you installed the debug build first, run `adb uninstall com.pulsetrack.app` before installing the release (different signing key; this erases app data).

### Google developer verification
Android is starting to restrict apps from unverified developers. It began on 30 September 2026 in Indonesia, Singapore and Thailand, and Google says it expands globally in 2027. To keep your link working, register in the Android Developer Console. A free hobbyist account allows up to 50 devices; wider distribution needs a full account.
Details: https://support.google.com/android-developer-console/answer/16561738

## F. Using the app
- **Setup tab:** grant Usage access, Accessibility, Notifications, Bluetooth and Battery exemption.
- **Widgets:** long-press the home screen > Widgets > PulseTrack. They refresh on events and about every 30 minutes.
- **AI:** Settings > choose provider > paste key > Save & test > choose model. Then Coach > AI report.
- **Focus mode:** Coach tab. Blocks chosen categories for 25, 50 or 90 minutes.
- **Report tab:** browse past days, or switch to the week view.
- **Settings:** tracked apps, your own categories, limits, export, history retention.

## G. Fixing detection
The detection rules are unverified guesses, and app updates change view IDs.
Turn on Settings > **Screen ID inspector**, open the wrong screen, return, tap **Copy last screen**, then edit `app/src/main/java/com/pulsetrack/app/domain/Classifier.kt`.

## Known limits
- Reels/Shorts counts are approximate.
- Calls and audio that continue off screen are not tracked.
- Battery drain is an estimate from level changes.
- Split screen counts only one app.
- Some banking apps refuse to run while a sideloaded accessibility service is on.
- Google Play publishing would need extra policy work (accessibility and usage access declarations).

## Project layout

    .github/workflows/release.yml   build and release on GitHub
    app/src/main/java/com/pulsetrack/app/
      domain/     categories, detection rules, analysis, drain estimate
      data/       database, settings, repository
      tracking/   accessibility service, Bluetooth
      work/ widget/ ai/ ui/ util/
    app/src/test/   unit tests
