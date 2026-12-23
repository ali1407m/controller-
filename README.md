# App Controller

## Build the APK
- Android Studio: Open this folder, let it sync, then Build > Build APK(s). Output: app/build/outputs/apk/debug/
- Or push to GitHub: Actions > Build APK > download the `apk` artifact.

## First run
Set a PIN, save the recovery code, then grant Accessibility and Usage Access in Settings.
On Android 13+, a sideloaded app may need App info > menu > "Allow restricted settings" first.

## Device Owner (optional, for uninstall protection)
1. Remove all accounts from the phone (a fresh or factory-reset phone is safest).
2. Enable USB debugging, then run: `adb shell dpm set-device-owner com.ali.appcontroller/.Admin`
3. Turn on the switches in Settings.
To remove: Settings > Remove Device Owner. Keep your PIN and recovery code; losing both may require a factory reset.

## Limits
- Without Device Owner the app can be uninstalled.
- Accessibility can be turned off, or app data cleared, from Android Settings, which stops blocking.
- Some phones kill background services; set battery use to Unrestricted.

## Test checklist
Block an app and open it; try a wrong PIN 5 times; unlock temporarily; set a 1 minute limit; reboot and retry.

## Backup
Settings > Backup saves profiles, rules and preferences to a file. The PIN is never exported.

## Not included
Room/DataStore/MVVM/WorkManager.
Android keeps detailed usage events for only a few days, so older days may show zero.
