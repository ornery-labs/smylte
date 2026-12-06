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

### M0 · One package that runs anywhere (XL)

**Done when** a second machine runs Smylte from a fresh checkout or package
with no file edited by hand. Sized XL, about 6 to 10 weeks: the first estimate
was L. It helps people trying Smylte from source as soon as parts land.

A prototype (2026-12-06, scratch only) ran Radicale 3.7.4 inside a Python
process:
- smylted's `DavClient`, over `httpx.WSGITransport` with a small `REMOTE_USER`
  wrapper, created a collection; its href was `/alice/<id>/`.
- Mounted at `/dav`, PROPFIND returned 207 with `/dav/alice/` hrefs.
- Radicale reads a request's body before it takes its storage lock and builds
  the whole response before returning, so deadlock is structurally unlikely.
  The open risk is speed: everything shares one Python process on a Pi.

#### M0 decisions (approved 2026-12-06)

1. **CalDAV apps sign in to `/dav` with a per-device app password** that
   smylted checks before passing `REMOTE_USER` to Radicale. Checking the account
   password would cost one scrypt hash on every DAV request.
2. **Collection hrefs stay as they are.** The internal client uses an empty
   `SCRIPT_NAME`, so stored hrefs are still `/<principal>/<id>/`, and external
   apps keep `/dav/…`. No database rewrite, no DAVx⁵ resync. The principal stays
   separate from the login name; a fresh install gets an opaque one.
3. **Plain http on the home network is allowed, with a warning.** The cookie's
   Secure flag follows the real scheme. TLS arrives with the relay.
4. **New dependency: `a2wsgi`**, to mount Radicale (a WSGI app) in the ASGI app.
5. **Secrets live in a file in the data directory by default**, not the OS
   keyring, so a backup of the data directory is complete everywhere. This
   deliberately weakens the earlier "key kept elsewhere" design.

#### 0 · Safety first

- 0.1 Stop the owner's Pi running M0 code early (S). `deploy/smylte-autopull.sh`
  pulls `main` every minute, and a crash or reboot starts new code even when a
  root migration is pending. Do M0 on a branch, or turn autopull off first.
- 0.2 Refuse to sync, loudly, when the database has live collections but the
  principal's storage is missing or empty (S). Discovery otherwise marks every
  such collection deleted and purges it (`sync/engine.py`, around 175-178), so a
  wrong `--data-dir` would tombstone everything on the first sweep.

#### 1 · Radicale in process

- 1.1 **Spike (M).** One `radicale.app.Application`, built from a generated
  config (multifilesystem in the data dir, `[auth] type=remote_user`,
  `owner_only` rights, `[web] type=none`, both error delays 0), shared by the
  `/dav` mount and an in-process `DavClient` transport. Point the test `dav`
  fixture at it. Stress test with a watchdog: API writes under the service lock,
  external PUT and REPORT through `/dav`, and `sync_all`, all at once.
  - **Go** if the stress test finishes without a hang or a storage-lock error,
    and API p95 on a Pi stays under an agreed limit (say 1 s) during a
    2,000-item REPORT.
  - **No-go fallback:** Radicale as a child process smylted supervises on
    loopback or a unix socket. Still one package, still no Caddy.
- 1.2 Add `radicale==3.7.4` and `a2wsgi` to `backend/requirements.txt` (S).
  Radicale's `vobject>=0.9.6` fits the 0.9.9 pin; it also pulls in pika,
  requests, libpass and defusedxml. **Done:** `pip check` clean in a fresh venv.
- 1.3 Mount it at `/dav` (M), after the app-password store (2.3, 2.5). The
  wrapper sets `REMOTE_USER` only after smylted has checked credentials, and
  drops `HTTP_X_SCRIPT_NAME`, every `HTTP_X_FORWARDED_*` and
  `HTTP_X_REMOTE_USER`: Radicale trusts a forged `X-Script-Name`, and any
  `X-Forwarded-*` puts it in reverse-proxy mode, which breaks a principal whose
  name starts with "dav" (both reproduced). **Done:** an authenticated PROPFIND
  gets 207 with `/dav/<principal>/…`; no credentials gets 401; forged headers
  change nothing.
- 1.4 The mount wrapper wakes the sync loop after a 2xx PUT, DELETE, MOVE,
  MKCOL, MKCALENDAR or PROPPATCH, through `loop.call_soon_threadsafe`, never
  taking the service lock (S). Delete `/internal/changed`, the hook secret and
  `deploy/smylte-notify`. **Done:** a PUT through `/dav` yields an SSE `sync`
  event within 1 s.
- 1.5 Remove `RADICALE_URL`, `RADICALE_USER`, `RADICALE_PASSWORD` and the TCP
  path (M: about 24 test and dev files, and `Settings` is a frozen dataclass
  built directly in 11 tests). **Done:** no `RADICALE_URL` left, suite green.

#### 2 · Data directory and first run

- 2.1 `__main__.py` takes `--host` (default 127.0.0.1), `--port` (default
  8080, which the panel expects), `--data-dir` and `--version` (M). The data
  directory defaults to `$STATE_DIRECTORY`, then `%LOCALAPPDATA%\Smylte`, then
  `$XDG_DATA_HOME/smylte`, and holds the DB, collections, `secrets.enc` and
  `secrets.key`. Note `mail/secrets.py` refuses a key inside the source tree,
  and today's default DB path is inside a checkout.
- 2.2 Generate the session secret once, 0600, written atomically, kept in the
  data dir (S). Remove the `mcp-dev-secret` fallback. **Done:** a session and a
  share link survive a restart.
- 2.3 A `users` table (id, login, password_hash, credential_id, dav_principal)
  that the authenticator reads (M). **Done:** imported credentials give the same
  `cv` as today.
- 2.4 First run with no user prints a one-time setup code; `POST /api/setup`
  takes it; `smylted set-password` recovers (M). The setup screen in the app is
  M2/M3 work.
- 2.5 One DAV app password issued from the CLI (`smylted dav-password`),
  stored hashed with its user id (S). The devices list and Revoke are M2.
- 2.6 The SPA ships inside the package, and a fresh checkout finds it too
  (S). `SMYLTE_STATIC` stays as a development override.
- 2.7 A small config file in the data dir for the operator settings the env
  file carries today: public URL, MCP on or off, Signal token, session TTL,
  CSP, kill switches (S).

#### 3 · What Caddy did

3.1 and 3.2 can start now.

- 3.1 Trust forwarded client addresses only from listed proxies (S), with
  127.0.0.1 on the Pi for the tunnel. uvicorn already defaults to that; make it
  explicit and stop `_client_ip` trusting a client's `X-Real-IP`. Must land
  before the migration, or the rate limiter can be bypassed.
- 3.2 The cookie's Secure flag follows the request scheme; warn when bound off
  loopback without TLS (S). **Done:** login over http works; https gets Secure.
- 3.3 Exempt `/dav` from the 1 MiB body cap; Radicale's own limit is 10 MB (S).
- 3.4 Derive the well-known CalDAV redirect from the mount; drop
  `SMYLTE_DAV_URL` (S).
- 3.5 Delete `Caddyfile.snippet`. A new `smylte.service` (a `smylte` system
  user, `StateDirectory`, no Radicale unit, LAN allowed when bound off loopback)
  and a `setup.sh` with no prompts (M). Needs 4.2 and 2.1: a system user cannot
  run a venv in someone's home under `ProtectHome`.

#### 4 · Versions and releases

- 4.1 One version: `__version__`, a dynamic pyproject version, `/healthz`
  and the CLI agree; drop the "phase0"/"phase1" strings (S).
- 4.2 An installable package: build system, runtime and test dependencies
  split, package data (`schema.sql`, fonts, `marks.json`, `web/`), a `smylted`
  console script (M). Needs 2.1.
- 4.3 A wheel and `SHA256SUMS` on `v*` tags (S to M). The desktop and Android
  clients keep `desktop-latest` for now. Per-OS bundles with Python inside move
  to M2 (image) and M3 (Windows installer).

#### 5 · CI

- 5.1 Tests use in-process Radicale instead of Docker (S, landing with 1.1 or
  1.5), in GitHub and GitLab both.
- 5.2 Add `ubuntu-24.04-arm` and `windows-latest` legs (M to L). The suite has
  never run on Windows: 14 test files assert file modes and 9 use bash.

#### 6 · Migrating existing installs

- 6.1 `deploy/migrations/0003-m0.sh` and a Python helper (M). Stops the
  services; checkpoints the WAL; copies `smylte.db` and
  `collection-root/<user>/` with names unchanged; moves `secrets.enc`,
  `secrets.key` and the pinned secrets backend; imports the user row, the
  password hash and the session secret byte for byte; carries `PUBLIC_URL`
  byte for byte (every `oauth_tokens` row depends on it); sets the forwarded
  proxy list; prints a new DAV app password; disables Radicale, Caddy's `/dav`
  and the hook. **Done:** on a copy of the Pi's state, the old session, a share
  link and the MCP token still work, sidecar row counts match, and DAVx⁵ syncs
  without downloading its collections again.
- 6.2 Repoint the Cloudflare tunnel in the dashboard (manual). The tunnel is
  token-based, so a script can't change its target without an API token.

#### 7 · Docs

- 7.1 Rewrite the README quickstart and `docs/DEPLOY.md` (M): both describe
  Caddy, a separate Radicale and the hook. Add third-party licence notices
  (Radicale is GPL-3.0-or-later).

#### Order

0 first. 1.1, 1.2, 2.1, 2.2, 3.1, 3.2 and 4.1 can start in parallel. Then 2.3 →
2.5 → 1.3 → 1.4 → 1.5 (with 5.1); 4.2 after 2.1; 3.5 after 4.2. 5.2 any time
after 5.1. 6 and 7 last.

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
