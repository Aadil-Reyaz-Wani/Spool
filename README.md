# Spool

Spool is an offline-first filament inventory app built with Kotlin Multiplatform and Compose Multiplatform. Android and iOS share the same UI, ViewModels and local database.

## Current functionality

- Track each physical roll, remaining grams, material, color and purchase price.
- Check whether a roll has enough filament for a print.
- Log successful and failed prints and estimate material cost.
- Weigh a partly used roll by subtracting its empty spool weight.
- Filter inventory and sort manufacturers alphabetically.
- Configure optional low-stock notifications. Android supports background checks; iOS checks on app open.
- Use guest inventory locally. Android supports optional Google sign-in and offline-first account sync. Importing guest inventory requires an explicit action.
- Review account conflicts and restore separate recovery copies. Account and guest inventories stay separate.
- Optional usage analytics on Android stays disabled until consent. Inventory tracking works without analytics.

Changing the display currency does not perform an exchange-rate conversion. Historic currency and purchase-rate snapshots are not yet available. Guest data is not a cloud backup. Device backup and reinstall recovery depend on platform configuration and require separate restore verification.

## Project layout

- `app`: thin Android entrypoint rendering `SharedApp()`.
- `shared`: common Compose UI, resources and platform services.
- `core/model`, `core/database`, `core/data`, `core/network`: shared models, Room database, repositories and networking.
- `feature/*`: shared ViewModels and Koin modules.
- `iosApp`: Swift/Xcode shell consuming the `Shared` framework.

Navigation uses Navigation 3. Dependency injection uses Koin. See [AGENTS.md](AGENTS.md) for conventions and the toolchain.

## Local development

Open the repository in Android Studio and sync Gradle. Configure your local Android SDK. Optional service configuration stays outside version control. Release builds require local `keystore.properties` and the signing keystore.

```sh
./gradlew :app:assembleDebug
./gradlew :shared:testAndroidHostTest :app:testDebugUnitTest :app:lintDebug
```

On macOS with Xcode and a simulator available:

```sh
./gradlew :shared:iosSimulatorArm64Test
```

Open `iosApp/iosApp.xcodeproj` to run the iOS app. Its build phase embeds and signs the shared framework. iOS Google sign-in and background cloud sync are not implemented.

## Download

[Spool on Google Play](https://play.google.com/store/apps/details?id=com.aadil.spool)

## License

MIT. See the repository license.

Built by Aadil Reyaz Wani.
