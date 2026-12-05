# Shellstead Privacy Policy

Effective 5 December 2026.

Shellstead is an SSH and SFTP client. It has no accounts, no advertising, no analytics and no servers of its own. **The developer does not collect, receive or share any data from your use of the app.**

## What the app stores on your device

Everything below stays on your device, in the app's private storage:

| Data | Details |
|---|---|
| Connection profiles | Name, host, port, username, authentication type, group, tags, jump host and port-forward rules |
| SSH private keys | Keys you generate or import. Each is encrypted with AES-256-GCM using a key held in the Android Keystore |
| Trusted host keys | The fingerprints of servers you have approved, used to detect a changed server |
| Snippets | Saved commands you create |
| Settings | Theme, font size, app lock and screenshot preferences |
| Crash reports | If the app crashes, a short report (the error and stack trace) is saved to private storage. It is never sent anywhere. It may contain a host name or user name that appeared in the error. You can delete it by clearing the app's data |

**Passwords are never saved.** You enter them each time you connect. They are kept in memory only while a session is open (so a dropped connection can reconnect) and are discarded when the session ends.

## Network use

The app connects only to the servers you configure, over SSH, and through a jump host if you set one. It makes no other network requests: no update checks, no telemetry, no third-party services. What you do on a server is between you and that server, and is governed by that server's own policies.

Port forwards you create open ports on this device (limited to the loopback address, so other devices cannot reach them) or on the server you are connected to.

## Backups you make

**Settings → Backup → Export** writes an encrypted file (AES-256-GCM, with a key derived from the passphrase you choose) to a location you pick. The app does not upload it. Anyone who has the file and the passphrase can read it, and the passphrase cannot be recovered, so keep both safe. Android's own Auto Backup is turned off for this app, so your keys and connections are not copied to a cloud account.

## Permissions

| Permission | Why |
|---|---|
| Internet | To connect to your servers |
| Network state | To reconnect when the network comes back |
| Foreground service (data sync) | To keep open sessions alive while the app is in the background |
| Notifications | To show the required notification while a session is kept alive |

The app reads and writes files only through Android's system file pickers, and only the files and folders you choose. It does not request storage permissions.

## Clipboard

When you copy text from the terminal, it goes to the system clipboard, which other apps may be able to read, as with any Android app. Paste only reads the clipboard when you tap Paste.

## Your control

- Delete a connection, key, trusted host or snippet in the app at any time.
- Uninstalling the app, or clearing its data in Android settings, removes everything it stores.
- Because nothing is sent to the developer, there is no developer-held data to request or delete.

## Children

Shellstead is a tool for system administration and is not directed at children. It collects no personal information from anyone.

## Changes and contact

If this policy changes, the new version will be published in the project repository with a new date. Questions or concerns: open an issue at https://github.com/Malik2027/shellstead/issues.
