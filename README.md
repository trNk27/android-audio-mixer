# Audio Mixer

An Android app that plays **two audio sources at the same time** and lets you mix them.

- **Two decks (A and B).** Each one plays a local audio file (from storage, Drive and so on) or a stream URL (MP3/AAC/OGG files, internet radio, HLS `.m3u8`).
- Each deck has play/pause, a seek bar, restart, loop, mute and a volume control.
- **Mixer:** a crossfader (both decks play at full level in the middle, and each fades out toward the other side), a master volume, and *Play both*, *Pause both* and *Restart both together*.
- Playback keeps going in the background and with the screen off. A notification has a *Pause all* button.
- Unplugging headphones pauses playback.
- The app remembers the loaded tracks, positions and mixer settings.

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
