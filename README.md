# ReelMeter

Live counter of time spent on Instagram Reels and YouTube Shorts, shown in a small pill beside the front camera, over the apps.

## Get the APK (no computer needed)
1. Make a new GitHub repo and upload everything in this folder (keep the `.github` folder).
2. Open the **Actions** tab. The "Build APK" run starts by itself and takes about 3 min.
3. Open the finished run and download **ReelMeter-apk**. Unzip it to get `app-debug.apk`.

You can also open this folder in Android Studio and press Run.

## Install on your phone
1. Open the APK and allow installs from that source.
2. **Android 13+:** go to Settings > Apps > ReelMeter > ⋮ (top right) > **Allow restricted settings**. If you skip this, the next step is greyed out.
3. Open ReelMeter and tap **Turn on the tracker**. Then go to Accessibility > ReelMeter and turn it on.
4. Open Instagram Reels and the counter starts.

## How it works
- An Accessibility service checks once a second which app is on screen and looks for the Reels/Shorts player (view ids `clips_viewer…`, `reel_…`).
- The counter is an accessibility overlay. It sits on top of full-screen reels and needs no separate "draw over apps" permission.
- ▶ means it is counting. ❚❚ means paused, for example on the Instagram feed or in DMs. After your daily limit (30 min by default) it turns red.
- It pauses when the screen is off or you pull down the notification shade.
- Data stays on the phone. The app has no internet permission.

## If it stops counting
Instagram and YouTube sometimes rename their internal view ids. If that happens:
- Turn on "Count all time in Instagram and YouTube", or
- Update the id lists `igIds` / `ytIds` in `ReelService.kt`.

Some phones (Xiaomi, Oppo, Vivo, Realme) close background services to save battery. Set ReelMeter's battery use to "No restrictions".
