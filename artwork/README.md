# Home wallpaper source

`android/app/src/main/res/drawable-nodpi/earix_home_background.webp` is the
supplied cosmic-purple portrait artwork used by the Home screen.

It is stored here as base64 parts (`earix_home_background.webp.b64.001` … `.004`)
because the build workspace that produced this change cannot commit binary files.
The Gradle task `assembleHomeWallpaper` (see `android/app/build.gradle.kts`)
concatenates the parts, base64-decodes them and writes the drawable into the app's
resource tree before every build, so the APK always carries the real image.

To replace the wallpaper later:

1. Put the new artwork here as a WebP, 768×1376 (or any portrait size).
2. Split it: `base64 -w0 artwork.webp | split -b 6700 -d -a 3 --numeric-suffixes=1 - artwork/earix_home_background.webp.b64.`
3. Update the expected part count in `assembleHomeWallpaper` if the number changes.

Once binary commits are possible again, delete the parts and commit the WebP
directly; the Gradle task can then go away.
