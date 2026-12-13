# GlobalMinusOne Privacy Policy

Last updated: 2026-12-14

GlobalMinusOne is an open-source, local-first Android productivity utility developed by `misaka02` (`https://github.com/misaka02/GlobalMinusOne`).

## 1. Local-First Data Storage
- All panel layouts, cards, preferences, notes, bookmarks, and local backups remain on your device by default.
- GlobalMinusOne does **not** operate any developer-owned backend server, analytics service, ad SDK, or telemetry pipeline.

## 2. Optional Cloud Sync (Google Drive & GitHub)
Cloud sync is strictly opt-in and disabled until you explicitly sign in and configure an encryption passphrase.

- **Google Drive (`drive.appdata` scope only)**:
  - GlobalMinusOne requests only the non-sensitive `https://www.googleapis.com/auth/drive.appdata` scope, which limits access exclusively to a hidden app-private folder (`appDataFolder`) in your own Google Drive.
  - GlobalMinusOne cannot read, list, modify, or delete any of your regular Google Drive files.
  - Before upload, your configuration archive is encrypted locally on your device with AES-256-GCM using a key derived from your chosen passphrase.
  - OAuth tokens and your encryption passphrase are stored locally in Android Keystore–encrypted preferences (`SECRET_NEVER_BACKUP`) and are never included in exported backups or sent to third parties.
  - GlobalMinusOne's use and transfer of information received from Google APIs adheres to the Google API Services User Data Policy, including the Limited Use requirements.

- **GitHub (Optional Private Repository Sync)**:
  - When enabled, GlobalMinusOne uploads the same locally AES-256-GCM encrypted archive to a private repository in your own GitHub account (default `globalminusone-sync`).
  - Access tokens are stored locally with Android Keystore encryption and can be revoked at any time from inside the app or your GitHub settings.

## 3. Data Deletion & Revocation
- You can disconnect cloud sync and clear all stored local tokens inside **Settings → Backup & Sync** at any time.
- You can revoke Google access at `https://myaccount.google.com/permissions` or GitHub access at `https://github.com/settings/applications`, and delete the synced snapshot or private repository directly.

## 4. Contact
For privacy questions or issues, please open an issue at `https://github.com/misaka02/GlobalMinusOne/issues`.
