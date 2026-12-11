# Audio Mixer

An Android app that plays **two audio sources at the same time** and lets you mix them.

- **Two decks (A and B).** Each one plays a local audio file (from storage, Drive and so on) or a stream URL (MP3/AAC/OGG files, internet radio, HLS `.m3u8`).
- Each deck has play/pause, a seek bar, restart, loop, mute and a volume control.
- **Mixer:** a crossfader (both decks play at full level in the middle, and each fades out toward the other side), a master volume, and *Play both*, *Pause both* and *Restart both together*.
- Playback keeps going in the background and with the screen off. A notification has a *Pause all* button.
- Unplugging headphones pauses playback.
- The app remembers the loaded tracks, positions and mixer settings.

## Other apps: play together and mix volume (Shizuku)

Normally Android lets only one media app play at a time: starting YouTube pauses Spotify, and the other way round. The **Other apps** card can switch this off for chosen apps. It denies those apps the `TAKE_AUDIO_FOCUS` permission, the same thing as running

```
adb shell cmd appops set com.google.android.youtube TAKE_AUDIO_FOCUS ignore
```

Changing another app's permissions needs ADB-level rights, which the app gets from [Shizuku](https://shizuku.rikka.app/):

1. Install Shizuku from the Play Store.
2. Turn on Developer options and then Wireless debugging.
3. Start Shizuku via Wireless debugging. After a reboot you have to do this again, but only when you want to change a switch.
4. In Audio Mixer, tap *Allow in Shizuku*, then turn on the switch for the app you start **second**.

Whether this works depends on the app: some apps refuse to play when they can't take the audio over. If that happens, turn the switch off for that app and try it on the other one.

### Volume per app

Each app in the list also has a **volume slider**. Shizuku runs a small helper (`VolumeUserService`) with shell rights. Because of those rights, Android's audio service gives the helper a handle to every app's audio player, and the helper calls `setVolume` on the players of the chosen app. Android applies this as a separate multiplier on top of the app's own volume; it's the same mechanism the system uses to lower music under a notification sound. The helper checks twice a second for new players, keeps running after Audio Mixer is closed, and stops when Shizuku stops (for example, after a reboot). The sliders can only turn an app down relative to the phone's media volume, not above it.

## Install on your phone

Every push builds the APK with GitHub Actions (`.github/workflows/build.yml`).

**The easiest way:** on your phone, open the repository's **Releases** page and pick the **latest** release. Download `AudioMixer.apk` and open it. The release is updated on every push to the default branch, or when you run the workflow manually: *Actions → Build APK → Run workflow*.

**Alternative:** *Actions → Build APK →* pick a run, then download the `AudioMixer-apk` artifact. It is a zip file with the APK inside.

The first time you install, Android asks you to allow installs from your browser or file manager ("Install unknown apps"). Every build is signed with the same key (`app/debug.keystore`), so newer builds install over the old one as updates.

## Build locally

```
./gradlew assembleRelease    # -> app/build/outputs/apk/release/app-release.apk
```

You need JDK 17+ and the Android SDK (platform 35).

## Notes

- Each deck is its own ExoPlayer instance. Android mixes the two output streams, and the app sets each player's gain. The gain is the deck fader × the crossfader curve × the master, and the faders use a squared curve.
- The decks don't take audio focus, so they don't stop each other. This also means other apps aren't paused automatically.
- The signing key in this repo is a throwaway debug key. It's fine for personal sideloading, but don't use it for apps you publish.
