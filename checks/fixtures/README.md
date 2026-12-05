# Synthetic Backup Fixture

`0.29.36-backup.swb.b64` is a base64-encoded SWB1 backup generated using unmodified `eb35fb6` Java sources (WorkbenchData, Archive, DailyLedger and Vault), not the implementation under test. It contains one fictional HDFC/UPI SMS dated 2025-01-01 and a synthetic note, with no personal data or credentials. Its public test-only passphrase is `synthetic-fixture-passphrase`. LegacyBackupCheck and BackupCompatibilityTest verify decryption, original fields, notes and repeated restore without duplicates, including a real Room restore on Android.
