# Amba Clip

Android app to download YouTube videos and cut them into clips. You can also crop a clip to vertical 9:16.

## Download

Get `AmbaClip.apk` from [Releases](https://github.com/tetsoe/AmbaClip/releases/latest).

Needs Android 10 or newer and an arm64-v8a phone.

## Note

This build is signed with the debug key unless a release keystore is set. Uninstall older debug builds before installing.

## Signing

Add `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` in the repo secrets to sign with your own keystore. Without them, the build uses the debug key.

## Build

Every push to `main` runs `.github/workflows/build.yml`. It builds `AmbaClip.apk` and uploads it to release `v1.0.0`.

Made by Ko Tetsoe.
