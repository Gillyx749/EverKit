# EverKit Web 1.1.1

Projects linked to notes, to-dos, knowledge, equipment and inventory, in your browser. It runs as one container and never connects to the internet by itself.

![A project in EverKit Web, on a computer and on a narrow screen](../docs/images/web.png)

*Made-up sample data.*

## Set it up

The ready-made image is `ghcr.io/gillyx749/everkit-web`, for ordinary PCs (amd64) and 64-bit ARM such as a Raspberry Pi 4 or 5.

**With Portainer:** open **Stacks**, then **Add stack**. Name it `everkit`, choose **Web editor**, paste in all of [stack.yml](stack.yml), set your time zone, and press **Deploy the stack**.

**With Docker Compose:** save [stack.yml](stack.yml) in a folder of its own, then run:

    docker compose -f stack.yml up -d

Then open `http://your-server:8085` and choose a password straight away. Until you do, anyone on your network could choose it.

**To build the image yourself:** run `docker build -t everkit-web web` in the main folder of this project, and put `everkit-web` on the image line of the stack.

## Your data

Everything is in the `everkit-data` volume (or the folder you chose):

- `vault/` holds your data in the same open format as the EverKit Android app: Markdown notes, and one small JSON file for each other thing.
- `backups/` holds a daily backup when something changed (the last 7), and the ones you make.
- `server/` holds the scrambled password, sign-ins and phone keys.
- `phone-backups/` holds the sealed backups that phones sent.

Removing the stack keeps the volume. Deleting the volume deletes everything, backups included, so download a backup now and then.

**Updating:** download a backup, change the version number on the image line of your stack, and update the stack. Keep your own folder and port lines as they are.

**Forgot the password:** delete `server/auth.json` in the data folder and restart the container, then choose a new one.

**From outside your home:** use a VPN such as Tailscale or WireGuard, or a reverse proxy with https. Do not open the port to the internet directly.

**Phones:** under **Backup and settings**, press **Connect a phone** and type the address and code into the EverKit app (Vault, then Server). The phone gets a key of its own, which you can cancel there. Use the server's Tailscale address to sync away from home; Tailscale encrypts the connection. Backups sent by phones are in `phone-backups/` and stay until you delete them.

**Notifications:** browsers only allow pop-up reminders on https addresses. Without https, reminders show at the top of the page while EverKit is open.

## Settings (all optional)

`TZ` time zone, `PUID` and `PGID` the user that owns the files (1000), `MAX_UPLOAD_MB` largest attachment (500), `EVERKIT_PASSWORD` first password, used only when none is set.

## Working on it

In this folder, `npm ci` fetches the four small libraries. `node server/server.mjs` with `DATA_DIR` set runs it. `npm test` checks saving, links, conflicts, backup and restore.

A new version number in `package.json`, once on GitHub, builds and publishes the image with that number.
