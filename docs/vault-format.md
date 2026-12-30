# EverKit vault format, schema 1

**Decision:** the folder is the authority. The app's database is only a search index and can be deleted at any time (Sections 01 and 08).

| Path | Content |
|---|---|
| `everkit-vault.json` | `format`, `schema`, `id`, `created`, `createdBy`. Written last when a vault is created, so a folder without it is not a vault. |
| `Notes/**/*.md` | Notes. Subfolders are allowed. |
| `Notes/Inbox/*.md` | Captured notes that have not been sorted. Ordinary notes in every other way. |
| `Records/Tasks/<id>.json` | To-dos. A trashed to-do stays here with a `trashed` time. One that came from a calendar file has its `calendarUid`, and `calendarMinutes` if it had a length. |
| `Records/Budget/Books.json`, `Reports.json` | The budget. `format` is `everkit-budget` and `schema` is 2. `tables` holds every record by table, with money in cents and dates as days since 1 January 1970. Reports holds the saved reports with their PDFs. Both are rewritten whole after each change. The working copy is a database in memory only. |
| `Records/Budget/Books.sealed`, `Reports.sealed`, `key.json` | The same once the owner sets a passphrase: AES-256-GCM with a random key, which `key.json` holds wrapped by the passphrase (PBKDF2-HMAC-SHA256). Once `Books.sealed` exists, the plain files no longer count and are removed. Losing `key.json` loses the budget. |
| `Records/Lists/<name>.json` | One file for each of Work, Habits, Skills, Plans (PC builds and virtual machines), Requests (web requests, with passwords and keys left out), Feedback (notes about EverKit itself: page, kind, text, time and app version), Shopping, Extras (AI bots and chats, and the emergency card), Holidays (state and own days off), Tax (own rates) and Calculators (those the owner made). `format` is `everkit-list/1`, or `/2` for Work since it gained overtime. Older files open as they are. A file that cannot be read, or is from a newer version, is reported and never overwritten. Money is in cents. |
| `Records/Projects/`, `Equipment/`, `Inventory/`, `Places/`, `Network/` `<id>.json` | Projects, equipment, inventory items, locations and network devices. The `parent` of a device is the one it runs on. |
| `Private/key.json` | The key for private notes, itself sealed with the passphrase. Without this file the private notes are lost. |
| `Private/<id>.sealed` | Private notes. |
| `Exports/*` | Spreadsheets, and results saved from the text and data tools. EverKit does not need them, so they are safe to delete once you no longer do. |
| `Attachments/*` | Files attached to notes and records, unchanged and under readable names. |
| `Trash/*.md` | Deleted notes, with `trashed` and `trashedFrom` in the header. |
| `AppData/Revisions/<note id>/<number>.md` | The last 20 earlier versions of a note. |
| `AppData/Configuration/settings.json` | Preferences: `theme`, `sections.off`, `favourites` (item IDs), `home.parts` (order of the home page), `menu`, `clocks`, `days` (a JSON list of `name`, `date`, `yearly`), `backup.last`. Snippets are ordinary notes in `Notes/Snippets`, and journal pages in `Notes/Journal`, titled by date. Labels hold `everkit://item/` and the item ID. |
| `AppData/Sync/<server vault id>.json` | What was last the same on this phone and on the owner's server: the projects sent, what each item looked like on both sides, which file has which name there, and which projects are archived. Never the access key, which stays in the app. Without this file nothing is lost, but the next sync asks more questions. |
| `AppData/Journal/*.pending.json` | Changes in progress. Normally empty. |
| `AppData/Recovered/` | Unexpected content found while finishing an interrupted save. |
| `AppData/checkpoint.json` | Size and SHA-256 of each file. Made by "Prepare vault for copy" and removed by the next change. Files over 16 MB record size only. |

## Notes
UTF-8 Markdown with a YAML header: `everkit: note/1`, `id` (UUID), `title`, `created`, `updated` (ISO 8601, UTC), `revision`, `tags`, and when used `attachments` (vault paths) and `links` (item IDs). Titles and tags use JSON quoting, which is valid YAML. Unknown header lines are kept.
Files added by hand need no header. EverKit does not alter them until they are edited in the app.

## To-dos
JSON with `format: everkit-task/1`, `id`, `title`, `details`, `steps` (a list of `text` and `done`), `allocated` and `completed` (dates), `due` (date), `remind` (clock time on that date), `repeat`, `anchor` (first date of a repeat), `priority`, `done`, `lastDone`, `links`, `created`, `updated`, `revision`. Unknown fields are kept.
Which reminders have already been shown is kept on the phone, not in the vault. A copied vault does not repeat old ones.

## Projects, equipment, items and locations
JSON with `format: everkit-record/1`, `id`, `kind`, `title`, `notes`, `fields` (named text values, kept as typed), `custom` (the owner's own fields), `parent` (ID of a location, or of the project it belongs to), `cards` (quick cards), `log` (dated lines, `amount` in cents), `attachments`, `links`, `created`, `updated`, `revision`, and `trashed` when in Trash. Unknown fields are kept. The field names of each kind are in `Records.kt`.

## Private notes
`key.json` holds `kdf` (PBKDF2-HMAC-SHA256), `iterations`, `salt` and `key`: a random 256-bit key sealed with AES-256-GCM under the passphrase key, with the text `everkit-private-key/1` as associated data. Each note is sealed with that random key and its own ID as associated data. Sealed data is a 12-byte nonce, then ciphertext and a 16-byte tag. Inside is JSON, `format: everkit-private-note/1`. Private notes are never put in the search index.

## Backups
A ZIP of the vault folder. The last entry, `everkit-backup.json`, lists each file with its size and SHA-256. Left out always: `AppData/Journal`, the checkpoint, and any `Backups` folder. A sealed backup (`.everkit`) is that ZIP encrypted as a whole: `EVKSEAL1`, iterations (4 bytes), salt (16), nonce prefix (7), then chunks of 65,536 bytes, each with a 16-byte tag. The nonce is prefix, chunk number (4 bytes), and 1 for the last chunk or 0. The 35-byte header is the associated data. Restoring only ever makes a new vault.

## Rules
1. **Saving.** Write the full change to the journal, write the file, read it back, remove the old name if renamed, then clear the journal entry.
2. **Recovery on opening.** A complete journal entry is finished. An incomplete one is discarded, because the real file had not been touched. Content that matches neither version is moved to `AppData/Recovered`.
3. **Outside edits.** If a file changed since it was opened, both versions are kept.
4. **Newer schemas** are refused without writing anything. A schema change needs a migration that keeps the original.
5. **Paths** are relative. Absolute paths and `..` are refused.

6. **Attaching a file.** A marker is written first. If the copy is cut short, the partial file is removed on the next opening. Taking a file off a note never deletes it.

## Not in schema 1
Tombstones for deleted IDs, and private records other than notes. Finance records must use the same sealing (Section 08).

## Knowledge
Built-in articles are part of the app and are not in the vault. The owner's own articles are ordinary notes in `Notes/Knowledge/`. A copy of a built-in article has the header line `basedOn: kit:<article>@<revision>`. Links to built-in articles and guides use IDs that start with `kit:`.

## From ContentsHQ
Records brought in from a ContentsHQ backup keep its IDs, so bringing the same backup in again adds nothing. An item's `damage`, `outcome`, `tech`, `techOn` and `finding` fields are for an insurance claim. The name and address used on reports are in the setting `report.owner`.

EverKit's file manager keeps deleted files in `.everkit-bin` at the top of the phone's storage, outside the vault.
