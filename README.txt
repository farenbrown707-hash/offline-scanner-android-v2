ANDROID ML KIT TEST BUILD - GITHUB ACTIONS

This is a SOURCE PROJECT, not a compiled APK. GitHub Actions builds an installable debug APK in the cloud. First build is unverified and may require a code correction if Gradle reports errors.

PHONE SETUP
1. Create a NEW private GitHub repository (suggested generic name: offline-scan-test). Do not use your existing Netlify PWA repository.
2. In Chrome Desktop Site mode, upload the CONTENTS of this ZIP to the repository root. Do not upload the ZIP as a single file.
3. Required root items: app/, .github/workflows/build-apk.yml, build.gradle.kts, settings.gradle.kts, README.txt.
4. To create nested directories from GitHub mobile, use Add file > Create new file and enter a path such as .github/workflows/build-apk.yml, then paste its content. GitHub browser uploads may not preserve folder structures when selecting individual files.
5. Commit to main. Open repository > Actions > Build Android test APK > Run workflow, or wait for the automatic push-triggered build.
6. Open the completed run. Under Artifacts download Offline-Garment-Scanner-debug-APK ZIP, extract it and open app-debug.apk on your Galaxy to install. Android may ask permission to install unknown apps.
7. If the workflow fails, open the build job and copy the FIRST red error message. Do not change unrelated working PWA code.

TEST LIMITATIONS
- Early native CameraX/ML Kit proof-of-concept; no CSV export or automatic record saving yet.
- Native QR and bundled Latin ML Kit OCR are on-device. No OCR.space/Netlify calls.
- Shows an eight-digit candidate after repeated detection; compare it with printed garment label.
- Do not distribute to operators before validating correct recognition and completing save/export and error-handling features.
- The debug APK is automatically signed with an Android debug certificate, for testing only.
