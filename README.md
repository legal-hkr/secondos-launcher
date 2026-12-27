# SecondOS Launcher

The home screen of SecondOS, a de-Googled operating system for smartwatches built from AOSP. It runs everything around the apps:

- **Watch faces and tiles**: The face, with tiles beside it
- **Apps**: The app list and an app for each of the watch’s two buttons
- **Notifications**: From the watch and the phone, with previews and replies
- **Playback**: Controls for music on the watch or the phone
- **Quick settings, screen lock and waking**: Including the always-on screen

Written in Kotlin, with screens in Jetpack Compose (Compose for Wear OS). It is a privileged system app of the SecondOS image (`secondos-vendor`, `apps/launcher`), signed with the platform key.

License: GPL-3.0 (`LICENSE`).
