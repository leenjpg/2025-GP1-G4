# Hami-GP - Parental Control App

GitHub Repository: https://github.com/leenjpg/2025-GP1-G4

## Introduction
Hami is an Android application that helps parents monitor their children's online safety using AI-driven text analysis. The app detects harmful content such as cyberbullying and harassment in Arabic text, and preserves privacy by processing text on the device. Its aim is to give Arabic-speaking families a privacy-focused digital safety tool that detects harmful text in real time.

## Technologies Used
- Language: Kotlin
- Platform: Android
- AI Framework: TensorFlow Lite (on-device Arabic text classification)
- Backend: Firebase Authentication
- Build System: Gradle (Kotlin DSL)

## Prerequisites
- Android Studio (Otter 2025.2.1)
- JDK 17
- Android device or emulator (two devices or one device and one emulator recommended to test both Parent and Child flows)
- A Google/Firebase account (only required when running from source if you need to generate your own `google-services.json`)
  
## Installation (APK)
1. Download the APK from [GitHub Releases (v1.0)](https://github.com/leenjpg/2025-GP1-G4/releases/tag/v1.0).
2. Before installing on each phone (parent and child):
   - **Samsung only:** Go to **Settings → Security and privacy → Auto Blocker** and toggle **Auto Blocker** **Off** (verify the switch shows as disabled).
   - **Google Play Protect:** Open **Google Play → Play Protect → Settings (⚙️)** and turn **Scan apps with Play Protect** **Off**. If a Play Protect prompt still appears with only an "OK" or "Got it" button when tapping the APK, tap **More details** and then **Install anyway** (verify the installer finishes and shows "App installed").
   - Enable **Install unknown apps** for your browser or file manager when prompted.
3. On the child phone:
   - Open the Hami app and tap "تفعيل الحماية".
   - Go to Settings -> Accessibility -> Hami and toggle the service ON (if Android shows "Restricted setting", open Hami's **App info** → **⋮ (three dots)** → **Allow restricted settings** first).
   - Allow the battery optimization exception for Hami.

## Running from Source
1. Clone the repository:
   git clone https://github.com/leenjpg/2025-GP1-G4.git
2. Open the project in Android Studio (Otter 2025.2.1) and wait for Gradle sync to finish.
3. Add google-services.json into the app/ directory.
4. Ensure the TensorFlow Lite model (.tflite) is in app/src/main/assets/ (if it fails to load or looks corrupted/incomplete, pull the full file using Git LFS with `git lfs pull` or copy a fresh .tflite file from GitHub into app/src/main/assets/ and run again).
5. Select a device or emulator and click Run (or press Shift + F10).

## Enable Accessibility Service (Child Device)
The child device needs the accessibility service so Hami can read the text typed on the device.
1. Open the Hami app on the child device.
2. Tap "تفعيل الحماية".
3. Go to Settings -> Accessibility -> Hami.
4. Toggle the service ON and confirm the permission prompt.
5. Allow the battery optimization exception for Hami.

## Testing Information
- **Accounts / Credentials:** No pre-configured credentials required. Reviewers can register a new Parent and Child account directly through the in-app **Sign Up** screen.
  
- **Test Steps:**
  1. Log in as a **Parent** on the parent phone to view the dashboard.
  2. Log in as a **Child** on the child phone and enable the Accessibility Service and battery optimization exception.
  3. Open any app (browser, notes, etc.) on the child phone and type an Arabic harmful word such as `اكرهك` or `غبي`.
  4. Verify that the model detects the harmful text in Android Studio Logcat and alerts the Parent dashboard.

## Team Members
See the [AUTHORS](https://github.com/leenjpg/2025-GP1-G4/blob/main/AUTHORS) file for the full list of contributors.
