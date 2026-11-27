# Google Play release notes

## Build variants

| Variant | Application ID | Target SDK | SMS access |
| --- | --- | --- | --- |
| sideload | app.smsworkbench.reports | 35 | Existing inbox and incoming SMS features |
| play | Configurable | 36 | Opt-in access to received SMS for supported bank alerts |
| playManual | Same as play | 36 | User-selected financial SMS XML or encrypted backup files |

All variants compile with API 36 and require API 26 or later. Version 0.27.0 uses code 55. Confirm the Play Console app record and its upload certificate before setting the permanent Play application ID. The repository defaults to app.smsworkbench.reports.play for candidate builds.

Build with Gradle 8.11.1 and JDK 17. Install Android SDK platform 36 first.

```sh
gradle :app:assembleSideloadRelease :app:bundlePlayRelease :app:bundlePlayManualRelease \
  -PplayApplicationId=your.confirmed.play.package \
  -PprivacyPolicyUrl=https://your.example/privacy
```

Sign the chosen AAB with the upload key registered for the confirmed Play record. Sign the sideload APK with the existing sideload key. If the SMS exception is declined, submit the playManual bundle using the same confirmed Play ID. Increment the version code if Play already has an artifact with that code.

## Play Console handoff

1. Open the app record and confirm the permanent package ID, Play App Signing setup, and upload certificate.
2. Publish the privacy policy at a public HTTPS URL and configure that same URL in the build and Play Console. Verify it in a signed build.
3. For play, request the SMS-based money management exception for READ_SMS and RECEIVE_SMS and provide a recording of the user disclosure, permission choice, and resulting bank-only archive. For playManual, audit the packaged manifest to confirm neither permission nor the incoming receiver is declared.
4. Complete Data safety based on the production app and the configured service providers. The app processes supported SMS locally, can write encrypted backups to user-chosen providers, and can send reviewed category totals and counts to a user-selected AI destination. Manual map pins can be sent to a map provider when a user opens Maps. Confirm downstream retention and processing before submitting Data safety answers.
5. Upload the correctly signed bundle to internal testing. On Android 16, verify system insets, navigation and dialogs. Exercise permission denial, bank-only imports and restore, clear and reconnect, balance estimates, transaction details, themes, trips, and map pins. Use the sideload APK to verify inbox, offers and OTP copying.

Policy references

- [Restricted SMS permissions and eligible exceptions](https://support.google.com/googleplay/android-developer/answer/10208820)
- [Target API requirements](https://developer.android.com/google/play/requirements/target-sdk)
