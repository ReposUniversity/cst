# FamilyFlow

FamilyFlow is an open-source Android app that helps families manage screen time through daily tasks, proof submissions, and caregiver-set limits.

[![Android CI](https://github.com/ReposUniversity/familyflow/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/ReposUniversity/familyflow/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Platform: Android](https://img.shields.io/badge/platform-Android%209%2B-green.svg)](https://developer.android.com/about/versions)
[![Language: Kotlin](https://img.shields.io/badge/language-Kotlin-purple.svg)](https://kotlinlang.org/)

The current app interface is in Brazilian Portuguese. The documentation is in English, and contributions to localization are welcome.

## Preview

Screenshots captured from the `medium_phone` Android emulator. The app UI in these previews is in Brazilian Portuguese.

<p align="center">
  <img src="docs/screenshots/familyflow-home.png" width="220" alt="Child dashboard with screen-time balance and monthly calendar">
  <img src="docs/screenshots/familyflow-tasks.png" width="220" alt="Child task list with daily rewards">
</p>
<p align="center"><em>Child dashboard and daily tasks</em></p>

<p align="center">
  <img src="docs/screenshots/familyflow-parent.png" width="220" alt="Caregiver areas for tasks, app limits, monthly review, and settings">
  <img src="docs/screenshots/familyflow-tasks-parent.png" width="220" alt="Caregiver controls for goals, allowance, and tasks">
</p>
<p align="center"><em>Caregiver menu and task management</em></p>

<p align="center">
  <img src="docs/screenshots/familyflow-parent-pin.png" width="220" alt="PIN screen protecting caregiver controls">
</p>
<p align="center"><em>Caregiver access protected by a PIN</em></p>

## What it does

- Children submit daily tasks and can attach a camera photo when a parent requires proof.
- Eligible tasks release their configured screen time immediately, once per task each day.
- Parents review submissions by day or task, approve evidence, and award one point per approved day.
- Parents set the value of a point and manage the child’s goal list, including marking a goal as delivered or paid in cash.
- A monthly calendar tracks completed days and the current streak.
- Parents can set a total daily limit, configure per-app limits, and block selected apps.
- Parent controls are protected by a PIN that can be changed in the app.

Task settings, approvals, the parent PIN, and proof files are stored on the device. FamilyFlow does not currently provide cloud accounts or a remote family dashboard.

## Requirements

- Android 9 (API 28) or newer
- JDK 21
- Android SDK Platform 34 or newer
- Android Studio (recommended)

## Build and install

```bash
git clone https://github.com/ReposUniversity/familyflow.git
cd familyflow
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On first launch, grant the permissions the app requests, including Usage Access and display over other apps. App blocking also requires enabling FamilyFlow’s Accessibility service. The initial parent PIN is `5151`; change it from the parent area before handing the device to a child.

The Android application ID is currently `io.github.childscreentime` to preserve compatibility with existing installations.

## Android limitations

Android controls access to system components such as Settings and the Play Store. The app can monitor and restrict apps using its granted permissions, but stronger restrictions on system apps may require managed-device or device-owner provisioning. Behavior can vary by Android version and device manufacturer.

## Project layout

```text
.
├── .github/
│   ├── ISSUE_TEMPLATE/
│   └── workflows/
├── app/
│   └── src/
│       ├── androidTest/
│       ├── main/
│       └── test/
├── docs/
│   └── screenshots/
├── CONTRIBUTING.md
├── LICENSE
└── README.md
```

## Development

Build the app:

```bash
./gradlew assembleDebug
```

Run local unit tests:

```bash
./gradlew testDebugUnitTest
```

Run instrumentation tests with an Android device or emulator connected:

```bash
./gradlew connectedDebugAndroidTest
```

GitHub Actions builds the project for pull requests and pushes to `main`. See [CONTRIBUTING.md](CONTRIBUTING.md) for setup and pull request guidance.

## Contributing and support

Bug reports and feature requests can be opened in [GitHub Issues](https://github.com/ReposUniversity/familyflow/issues). Please avoid posting children’s personal information, photos, PINs, or private device logs.

## License

FamilyFlow is available under the [MIT License](LICENSE).
