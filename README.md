# FamilyFlow - Open Source Parental Control

![License](https://img.shields.io/badge/license-MIT-blue.svg)
![Android](https://img.shields.io/badge/platform-Android-green.svg)
![API Level](https://img.shields.io/badge/API-28+-orange.svg)
![Build Status](https://img.shields.io/badge/build-passing-brightgreen.svg)

A Kotlin Android app for family-managed screen time. Children submit completed tasks to earn screen time and one point per approved day.

## 🌟 Features

### Core Functionality
- **Task-earned screen time**: Parents can approve tasks manually or enable immediate daily release per task
- **Parent review queue**: Review manual tasks, approve them, or request a change with feedback for the child
- **Automatic daily tasks**: Release the configured minutes immediately when submitted, with one submission per task each day
- **Evidence options**: Tasks can require a photo; the child may also add a short note
- **Daily time control**: Set a device's daily base allowance; approved task rewards add to it
- **Unlock today**: A parent can temporarily lift the screen-time limit until the end of the current day
- **Monthly allowance**: Earn one point per calendar day with an approved task; parents set the value of each point
- **Child calendar and streak**: See completed days, the current consecutive-day streak, and the estimated monthly allowance
- **Goal wishlist**: Children suggest goals; parents approve each suggestion and set or edit its price, then the child picks one current goal
- **Protected parent area**: Parent controls require a PIN (initial PIN: `5151`), which can be changed in the app
- **Child view**: Shows time used and available, tasks, review status, and approved minutes

### Advanced Features
- **Per-device profile**: Set the child's display name for this installation
- **Daily task templates**: Start with common chores and create family-specific tasks
- **Local storage**: Task submissions, evidence references, and PIN data stay on the device
- **Foreground monitoring**: Existing usage tracking and blocking service continue to enforce the daily allowance

## 🚀 Quick Start

### Prerequisites
- Android 9.0 (API level 28) or higher
- Android Studio Arctic Fox or later
- Gradle 8.0+

### Installation

1. **Clone the repository**
   ```bash
   git clone https://github.com/childscreentime/cst.git
   cd cst
   ```

2. **Build the project**
   ```bash
   ./gradlew assembleDebug
   ```

3. **Install on device**
   ```bash
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

### First Time Setup

1. **Grant Required Permissions**
   - **Usage Access (CRITICAL)**: Settings → Special access → Usage access → Child Screen Time → Enable
     - *App will not function without this permission and will exit if denied*
   - System Alert Window (Settings → Special access → Display over other apps)
   - Device Administrator (Settings → Security → Device admin apps)

2. **Set up the parent area**
   - Open **Área dos pais** and enter the initial PIN `5151`
   - Set the child's name and daily base allowance
   - Edit the starter task list or add new tasks and rewards
   - Change the PIN from the parent area

3. **Review tasks**
   - The child submits a task and any required photo
   - Tasks with automatic daily release add their minutes immediately when the child submits, once per task each day
   - Other tasks wait for a parent to approve the submission or request a change
   - Each reward is added once to that day's allowance
- Each date with at least one approved task counts as one point, even if several tasks were completed that day
- The app shows the month's points multiplied by the value per point as an estimated allowance; parents set that value in the parent area

The profile and controls apply to this installation. There is no shared parent account or remote family dashboard yet. Android's system Settings app is controlled by Android itself; fully blocking it requires provisioning the device as a managed/kiosk device.

## 📱 Architecture

### Core Components

```
├── core/
│   ├── ScreenTimeApplication.kt     # Application class and initialization
│   ├── TimeManager.kt               # Time tracking and blocking logic
│   ├── DeviceSecurityManager.kt     # Device identity and message encryption
│   └── NotificationHelper.kt        # Notification management
├── service/
│   ├── ScreenLockService.kt         # Foreground service for monitoring
│   ├── ScreenTimeWorker.kt          # Background worker for resilience
│   └── ParentDiscoveryService.kt    # Optional parent-device discovery
├── ui/
│   ├── activities/
│   │   ├── MainActivity.kt          # Permission checks and app entry point
│   │   └── StatusActivity.kt        # Usage statistics display
│   └── fragments/
│       ├── FirstFragment.kt         # Primary UI controls
│       ├── SecondFragment.kt        # Settings and configuration
│       └── StatusFragment.kt        # Usage status display
├── model/
│   ├── Credit.kt                    # Time credit data structure
│   └── CreditPreferences.kt         # Persistent storage
└── utils/
    ├── Utils.kt                     # Utility functions
    └── AdminPasswordDialog.kt       # Admin password dialog
```

### Key Design Patterns

- **Foreground Service**: Ensures continuous monitoring even when app is backgrounded
- **Observer Pattern**: Real-time UI updates based on time changes
- **Strategy Pattern**: Different monitoring strategies based on remaining time
- **Singleton Pattern**: Global application state management

## 🔧 Configuration

### Time Management

Parents set the daily base allowance in the protected area. Each approved task adds its configured reward to that day's allowance; the same submission cannot grant time twice. The next day starts from the saved daily base allowance.

### Service Configuration

```xml
<!-- Manifest configuration for foreground service -->
<service 
    android:name=".service.ScreenLockService"
    android:enabled="true"
    android:exported="false"
    android:foregroundServiceType="specialUse">
    <property 
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="Screen time monitoring and parental control" />
</service>
```

### Permissions Required

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>
<uses-permission android:name="android.permission.PACKAGE_USAGE_STATS"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM"/>
```

## 🛠️ Development

### Building from Source

1. **Setup Development Environment**
   ```bash
   # Install Android SDK and tools
   # Set ANDROID_HOME environment variable
   export ANDROID_HOME=/path/to/android-sdk
   ```

2. **Build Debug Version**
   ```bash
   ./gradlew clean assembleDebug
   ```

3. **Run Tests**
   ```bash
   ./gradlew test
   ./gradlew connectedAndroidTest
   ```

4. **Build Release Version**
   ```bash
   ./gradlew assembleRelease
   ```

### Key Classes Overview

#### TimeManager.kt
Central time management and blocking logic:
```kotlin
// Update blocking state based on current usage
fun updateBlockedState(context: Context): Boolean

// Extend time with admin privileges  
fun directTimeExtension(context: Context, minutes: Int)

// Extend time using available credits
fun extendTimeWithCredits(context: Context, minutes: Int): Boolean
```

#### ScreenLockService.kt
Foreground service for persistent monitoring:
```kotlin
// Show/hide blocking overlay
fun updateBlockingOverlay()

// Bring app to foreground for media interruption
private fun bringAppToForeground()

// Handle periodic time checks
private fun setupPeriodicChecks()
```

### Adding New Features

1. **Fork the repository**
2. **Create a feature branch**: `git checkout -b feature/amazing-feature`
3. **Make your changes** following the coding standards
4. **Add tests** for new functionality
5. **Update documentation**
6. **Submit a pull request**

## 🔍 Troubleshooting

### Common Issues

**App stops monitoring after some time**
- Check battery optimization settings
- Ensure foreground service permissions are granted
- Verify device administrator is enabled

**Blocking overlay doesn't appear**
- Confirm System Alert Window permission
- Check if device has overlay restrictions
- Verify service is running in foreground

**Usage tracking shows 0 minutes**
- Grant Usage Access permission (required for app to function)
- Restart the app after permission grant
- If permission is denied, app will exit with error message

**App won't start or exits immediately**
- Check if Usage Access permission is granted
- Go to Settings → Special access → Usage access → Child Screen Time → Enable
- App requires this permission and cannot function without it

### Debug Logging

Enable debug logging by filtering logcat:
```bash
adb logcat | grep -E "(TimeManager|ScreenLockService|ScreenTimeWorker)"
```

### Performance Monitoring

Monitor service health:
```bash
adb shell dumpsys activity services io.github.childscreentime
```

## 📊 Testing

### Unit Tests
```bash
./gradlew test
```

### Integration Tests
```bash
./gradlew connectedAndroidTest
```

### Manual Testing Checklist

- [ ] Time tracking accuracy over extended periods
- [ ] Blocking overlay appearance and persistence
- [ ] Hardware key blocking effectiveness
- [ ] Service survival after app kill
- [ ] Battery optimization impact
- [ ] Permission handling on different Android versions

## 🚢 Deployment

### Automated Release Pipeline

The project includes automated deployment to both GitHub Releases and Amazon Appstore via GitHub Actions.



## 🤝 Contributing

We welcome contributions! Please see [CONTRIBUTING.md](CONTRIBUTING.md) for detailed guidelines.

### Quick Contribution Guide

1. Check existing issues or create a new one
2. Fork the repository
3. Create a feature branch
4. Make your changes with tests
5. Submit a pull request

## 📄 License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.

## 🙏 Acknowledgments

- Android Open Source Project for core platform capabilities
- WorkManager library for background task management

## 📞 Support

- **Issues**: [GitHub Issues](https://github.com/childscreentime/cst/issues)
- **Discussions**: [GitHub Discussions](https://github.com/childscreentime/cst/discussions)
- **Wiki**: [Project Wiki](https://github.com/childscreentime/cst/wiki)


