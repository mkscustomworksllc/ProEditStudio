# ProEditStudio Android update signing

Android only accepts an in-place APK update when the new APK has the same application ID and is signed with the same signing certificate as the installed app. The app keeps the ID `com.mkscustomworks.proeditstudio`; the CI workflow automatically assigns a higher version code from the GitHub Actions run number on every build.

## One-time signing key

Create a private release keystore on a trusted computer. Keep a secure backup. **Never commit the keystore or its passwords to this repository.** Losing this key means future APKs cannot update installs signed with it.

Linux/macOS:

```bash
keytool -genkeypair -v -keystore proeditstudio-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias proeditstudio
base64 -w 0 proeditstudio-release.jks
```

Windows PowerShell (after creating the keystore with `keytool`):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("proeditstudio-release.jks"))
```

In GitHub, open **Settings → Secrets and variables → Actions → New repository secret** and add:

- `ANDROID_KEYSTORE_BASE64`: the complete base64 output (one line)
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: `proeditstudio` (or the alias you chose)
- `ANDROID_KEY_PASSWORD`: key password

Once all four secrets exist, pushes to `main` produce a release-signed `ProEditStudio-update.apk`. Without them, Actions deliberately produces a debug-only APK that is not suitable for updating a release-signed install.

## First install and future updates

The earlier CI builds were debug APKs signed by temporary GitHub runner keys. Android cannot update those with a separately signed release APK. To move to the permanent release key, uninstall the currently installed debug build once, then install the first release-signed APK. After that, each later release APK can be installed over the existing app without uninstalling it, provided the version code increases and the same keystore is retained.

The app's project files are stored in app-private storage. Uninstalling can remove them; export or back up any important project media before the one-time migration.
