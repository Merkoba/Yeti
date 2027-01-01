# Notes for agents

## Releasing a new version

Whenever you build a release APK for a new version of Yeti, publish it as a GitHub release automatically, without asking first, then notify the user that you just did. Debug and test builds don't count.

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Run the tests and build the release APK (see the README).
3. Check that the APK is signed with the Yeti key. `apksigner verify --print-certs` must show this SHA-256 digest:

   ```
   b21f90b3b6f32280c8305afee36d0d54dfff95f2d630ec59cd40c3484fd6cfa0
   ```

4. Commit and push to `main`, and check that the push arrived.
5. Create a release on that commit with the tag `v<versionName>` and the title `Yeti <versionName>`. In the notes, say what changed in plain language, for the people who use the app.
6. Attach the APK as `yeti-<versionName>.apk`.
7. Download the attached file and compare its checksum with your build. Then tell the user the version, what changed and the link. If any step failed, say so.

Some sessions, such as Claude Code in the cloud, aren't allowed to create releases. Then do steps 1 to 4, send the user the APK named as in step 6, and give them a link to GitHub's new release page with the tag, title and notes filled in, so they only have to attach the file and publish. Say clearly that the release isn't out yet.

Never replace the APK of a published version. If something is wrong with it, release a new version.

Never commit `yeti.keystore`, `keystore.properties` or APK files. Every release must be signed with the same `yeti.keystore`, or it won't install over the existing app.

Both files are in the `yeti` folder of the private repo `madprops/keys`. If they aren't in the project root, copy them from there. If you can't reach that repo, ask the user for access. Never create a new key.
