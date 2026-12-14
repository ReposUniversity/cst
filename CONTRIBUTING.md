# Contributing to FamilyFlow

Thanks for helping improve FamilyFlow. Bug reports, documentation fixes, translations, and code contributions are welcome.

## Before you start

- Search [existing issues](https://github.com/ReposUniversity/familyflow/issues) before opening a new one.
- Open an issue first for larger changes so the maintainers can agree on the scope.
- Keep reports free of children’s personal information, photos, PINs, and unredacted device logs.

## Development setup

You will need Android Studio, JDK 21, and Android SDK Platform 34 or newer.

```bash
git clone https://github.com/ReposUniversity/familyflow.git
cd familyflow
./gradlew assembleDebug
```

## Verify your changes

Run the unit tests:

```bash
./gradlew testDebugUnitTest
```

For Android or UI changes, also run the instrumentation tests when an emulator or device is available:

```bash
./gradlew connectedDebugAndroidTest
```

Please include the commands you ran in your pull request. If a check could not run, say why.

## Pull requests

1. Create a focused branch from `main`.
2. Make the smallest complete change that addresses the issue.
3. Update documentation when behavior or setup changes.
4. Include screenshots for user-interface changes, and use synthetic data in them.
5. Open a pull request with a clear summary, verification notes, and any remaining limitations.

The pull request template includes a checklist to help with review.

## Localization

The current interface is in Brazilian Portuguese and the project documentation is in English. Translation contributions are welcome. Keep new user-facing copy in Android string resources where practical, and include the target locale in the pull request description.
