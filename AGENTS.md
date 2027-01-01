# Notes for agents

## Releasing a new version

Every new version gets a GitHub release with its APK, without asking the user first. GitHub does it: when a push to `main` raises the version, `.github/workflows/release.yml` tests, builds, signs and publishes it.

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add the version to the top of `CHANGELOG.md`, in plain language for the people who use the app. This becomes the release notes, and the release fails without it.
3. Run the tests and build the release APK (see the README).
4. Commit and push to `main`, and check that the push arrived.
5. Wait for the release `v<versionName>` and check that it has `yeti-<versionName>.apk`. Then tell the user the version, what changed and the link. If it failed, say so.

The workflow signs with the repository secret `YETI_KEY`, which only the user can set. Its value is in `yeti/github-secret.txt` in `madprops/keys`: a base64 `tar.gz` of `yeti.keystore` and `keystore.properties`. Never print it. Without the secret, the workflow only shows a warning.

Never replace the APK of a published version. If something is wrong with it, release a new version.

Never commit `yeti.keystore`, `keystore.properties` or APK files. Every release must be signed with the same `yeti.keystore`, or it won't install over the existing app.

Both files are in the `yeti` folder of the private repo `madprops/keys`. If they aren't in the project root, copy them from there. If you can't reach that repo, ask the user for access. Never create a new key.
