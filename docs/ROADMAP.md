# Roadmap to v1: Smylte for ordinary people

Written 2026-12-06. This is the plan, not the record: edit it as decisions change.

## Where we are

There is no v1 and no unit has shipped. Today Smylte is source code for people
who want to try it, installed by hand on a Linux box:

- smylted listens only on `127.0.0.1:8080` (`backend/smylted/__main__.py`).
- Radicale must already be running, Caddy routes `/dav` to it, and systemd keeps
  both up (`docs/DEPLOY.md`, `deploy/smylte.service`).
- `deploy/setup.sh` is written for one person's Pi and user name.
- The desktop clients host no server; they forward `/api` to one
  (`desktop/Smylte.Desktop/LocalServer.cs`).

v1 is the point where an ordinary person can use it. Desk units, with a Pi
inside as the server, ship after v1.

## What v1 means

v1 is done when all of these hold:

1. A new desk unit joins the home Wi-Fi from a phone.
2. A phone pairs by scanning a QR code on the unit's e-paper panel.
3. The phone works away from home, through the relay.
4. The unit updates itself and rolls back a bad update.
5. It backs up off the box, and a backup restores.
6. Reminders arrive without the owner's signal-bot.
7. A lost phone can be revoked.
8. Nobody touches a terminal.

Running the same server on an always-on Windows or Linux PC is also part of
v1, after the unit.

## Decisions taken (2026-12-06)

- **Who hosts.** Both a desk unit (a Pi inside) and a desktop PC, from one
  headless server package. The unit comes first. No hosted service that holds
  users' data.
- **Radicale runs inside smylted**, mounted at `/dav`, not as a separate
  process. That removes Caddy's `/dav` split and the bash storage hook
  (`deploy/smylte-notify`).
- **Reaching the server from outside the home is through a relay we run**, and
  it may come before v1. The relay forwards TLS by name (SNI) and never holds
  the keys. Each unit gets a name under a domain we own and gets its own
  certificate through our DNS (DNS-01), so phones and browsers trust it with no
  warnings, at home and away. At first all traffic can go through the relay;
  going direct on the home network is an optimisation for later.
- **One person per server until after v1.** Device tokens carry a user id from
  the start, so households do not mean re-pairing everyone later.
- **Breaking changes land now.** The only installs are trial ones. Each needs a
  one-off migration script, not a supported upgrade path.

## Milestones

Sizes: S under a day, M days, L one to two weeks, XL more.

### M0 · One package that runs anywhere (L)

- Radicale in process. Do the spike first: Radicale is a WSGI app, and httpx
  can call it in-process (`httpx.WSGITransport`). The risk to test is the
  process-wide lock held across CalDAV calls (`backend/smylted/app.py`,
  `backend/smylted/notify/scheduler.py`), now that the server would be calling
  itself.
- No environment file needed. Add `--host`, `--port` and `--data-dir`.
  Generate the session secret, hook secret and DAV credentials on first start
  and keep them in the data directory. Today startup fails without a password
  hash, and an unset session secret is lost at every restart.
- Take the remaining Caddy duty, trusting `X-Real-IP`, into an explicit setting.
  The body cap, the well-known redirects and the `/internal` gate are already in
  the app.
- Versioned releases. The desktop updater follows a rolling `desktop-latest`
  build of `main` (`.github/workflows/desktop-release.yml`,
  `desktop/Smylte.Desktop/Updater.cs`), which is fine for trial installs and
  wrong for strangers' data. Expose the version: `__version__` is still
  `0.0.0-phase0`.
- CI for the backend on aarch64 Linux and on Windows. Today it runs on Ubuntu
  x86 only.

**Done when** a second machine runs Smylte from a fresh checkout or package
with no file edited by hand. This helps people trying it from source straight
away.

### M1 · Your data (L)

- Export: `.ics` per calendar and list, and an everything zip. The Android save
  bridge carries text only (`frontend/src/android.ts`), so the zip needs a
  binary path.
- Import `.ics` with a preview and a duplicate check. It needs a raw-PUT path,
  because the create path mints a new UID and rebuilds the event
  (`backend/smylted/sync/engine.py`), which would lose recurrences. Read the
  upload body directly: `python-multipart` is not a dependency. CSV comes later,
  if at all: Google Tasks has no CSV export, and Outlook's CSV is its own format.
- Scheduled, WAL-safe backups of the Radicale collections, the sidecar tables
  and the secrets key, to a place off the box, plus restore. The backup section
  of `docs/DEPLOY.md` is the spec, including its restore hazards: re-sent
  reminders, revived share links, mail suggested again.

**Done when** a Google Calendar export imports with its repeats intact,
Settings shows the last backup, and a restore onto a clean machine works.

### M2 · The desk unit (XL)

- A system image for the Pi with the M0 package, started by systemd.
- Wi-Fi setup with no keyboard: a setup hotspot or Bluetooth, driven from the
  phone.
- Pairing on the panel: the e-paper shows a QR code with the unit's name and a
  short-lived, single-use code. The phone trades it for a token of its own.
- Per-device tokens and a devices list with Revoke. The apps now store the
  account password (`android/README.md`), so ending one session does not stop a
  stolen phone signing in again.
- The relay and per-unit names and certificates (see Decisions).
- Unattended updates with rollback: signed images, A/B or an equivalent, a
  backup before each update, and migrations that run without a git checkout.
- A way to get reminders that needs no signal-bot. Android has no notification
  code today, and Telegram was removed on purpose (`backend/smylted/app.py`).
  The `Notifier` takes a `SignalSender`, not an interface
  (`backend/smylted/notify/scheduler.py`).
- Storage that will not wear out: SD cards fail under a database. Prefer other
  storage if the hardware allows it; off-box backup from M1 either way.
- Password reset from the device itself, and a status page: running, last sync,
  last backup, reachable.

### M3 · Hosting on a desktop PC (XL)

- The desktop app installs the M0 package and supervises it.
- A tray icon, start at login (hidden), and keep-awake while on mains power.
  GTK 4 has no tray, and stock GNOME shows none, so Linux needs a plan for a
  server that would otherwise run invisibly.
- Signed Windows builds. An unsigned exe that opens a listening port meets
  SmartScreen and a firewall prompt on the first run.
- Settings cleaned up: nothing an ordinary person needs is set only in the
  environment, developer options sit under Advanced, and About shows the version
  and an update button.

### After v1

- Households (several users, notifications per person).
- Offline edits on devices, starting with creating and completing tasks only.
  The read-only cache and offline banner already exist (`frontend/src/cache.ts`).
  Full offline editing of events needs recurrence on the device and merging with
  other CalDAV clients.
- Backups to Google Drive. Pointing the backup folder into a synced Drive or
  Dropbox folder gives most of the value first.
- A Mac client.
- Telegram, which needs outbound network access the current systemd sandbox
  blocks.
- Going direct on the home network instead of through the relay.

## The task list, mapped

The items under "Make Smylte usable by ordinary people":

| Item | Where |
|---|---|
| apps that host on your machine (awake, startup, tray) | M3 |
| automatic backups and restore (later: Google Drive) | M1; Drive after v1 |
| clean up settings | M3 |
| easy one click updates | M0 (releases), M2 (unit), M3 (desktop) |
| first-time setup flow | M2 (Wi-Fi, pairing), M3 (desktop) |
| import from Google, Apple and Outlook, plus export | M1 |
| local storage on devices when the home computer sleeps | after v1 |
| revoke a paired device | M2 |
| simple way to set up Signal or Telegram | M2 (one channel); Telegram after v1 |
| pair a device without a website | M2 |

Added here, not in the list: reaching the server from outside the home (the
relay), Wi-Fi setup for the unit, password reset, a status page, versioned
releases, unattended updates with rollback, and storage that lasts.

## Open questions

- Which reminder channel ships in v1: Android notifications, email, or both?
- What storage the desk unit has besides the SD card.
- How the relay is paid for and run (its uptime is now part of the product).
