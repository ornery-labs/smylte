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
- **Testers get an instance each on a shared machine** (2026-12-07). Each has
  its own login, data, secrets and hostname, so no route can leak one person's
  calendar to another. One database holding many people's data (a hosted
  Smylte) would reverse "no hosted service" above: a product decision with its
  own milestone and security review, not part of v1.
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
    loopback (not a unix socket, which Windows cannot serve; see M2a B3).
    Still one package, still no Caddy.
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
  directory defaults to `$STATE_DIRECTORY`, then `%LOCALAPPDATA%\Smylte\data`,
  then `$XDG_DATA_HOME/Smylte/data`, and holds the DB, collections, `secrets.enc` and
  `secrets.key`. Note `mail/secrets.py` refuses a key inside the source tree,
  and today's default DB path is inside a checkout. The `data` subfolder keeps
  server data apart from the desktop client's files and from any folder the
  user picks (amended 2026-12-07, M3 decision 8).
- 2.2 Generate the session secret once, 0600, written atomically, kept in the
  data dir (S). Remove the `mcp-dev-secret` fallback. **Done:** a session and a
  share link survive a restart.
- 2.3 A `users` table (id, login, password_hash, credential_id, dav_principal)
  that the authenticator reads (M). **Done:** imported credentials give the same
  `cv` as today.
- 2.4 First run with no user prints a one-time setup code; `POST /api/setup`
  takes it; `smylted set-password` recovers (M). The code is also written to
  an owner-only file in the data dir, for the desktop app to read (M3). The
  setup screen in the app is M2/M3 work.
- 2.5 One DAV app password issued from the CLI (`smylted dav-password`),
  stored hashed with its user id (S). The devices list and Revoke are M2.
- 2.6 The SPA ships inside the package, and a fresh checkout finds it too
  (S). `SMYLTE_STATIC` stays as a development override.
- 2.7 A small config file in the data dir for the operator settings the env
  file carries today: public URL, MCP on or off, Signal token, session TTL,
  CSP, kill switches (S).
- 2.8 Hosting testers (S to M): a `deploy/smylte@.service` template that runs
  one instance per data dir and port, and a `docs/DEPLOY.md` page on adding a
  tester (Radicale user, hostname on the tunnel, Signal and mail left off).
  Until 1.5 removes the storage hook, `deploy/smylte-notify` posts to port 8080
  only, so it must reach the instance that owns the changed collection.
  Needs 2.1. **Done:** two instances on one Pi with separate logins; an edit
  in one never appears in the other, and each sees its own phone's edits
  within seconds.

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
  to M2 (image) and M3 (A1 to A3; there is no installer in v1).

- 4.4 `PRAGMA user_version` in `init_db`; refuse to start on a database newer
  than the code (S). Moved here from M2 so the M0 migration and M1 restore can
  check it. `init_db` already runs additive `ALTER TABLE`s at startup; the
  rollback hazards are its data rewrites (the ledger change, the settings
  scrub).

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

0 first, then 2.1 and 2.8 at once (pulled forward 2026-12-07, so a tester can
be hosted early). 1.1, 1.2, 2.2, 3.1, 3.2 and 4.1 can start in parallel. Then 2.3 →
2.5 → 1.3 → 1.4 → 1.5 (with 5.1); 4.2 after 2.1; 3.5 after 4.2. 5.2 any time
after 5.1. 6 and 7 last.

### M1 · Your data (XL)

**Done when** a Google Calendar export imports with its repeats intact,
Settings shows the last backup, and a restore onto a clean machine works.
Sized XL, about 7 to 9 weeks: the first estimate was L. Export can start
alongside M0.

#### M1 decisions (approved 2026-12-06)

1. **Export and backup are different things.** Export is portable: one `.ics`
   per list and calendar, plus `app-data.json` with what has no `.ics` form (day
   notes, day plans, habits, per-task pins, order and estimates), keyed by
   collection id because names are not unique. It cannot be imported back.
   Backup is a snapshot of the data directory, because a restore needs every
   table with its hrefs unchanged (sidecar rows are keyed by href, shares by
   slug).
2. **Duplicates on import are matched by UID within the target.** An identical
   copy is skipped. A changed copy is skipped by default and replaced on request.
   No fuzzy title-and-time matching.
3. **Imported alarms are kept as they are in M1.** Smylte reminders reach the
   owner only through signal-bot until M2's reminder channel, so converting
   VALARMs now would drop every alarm for anyone without it. ATTENDEE and
   ORGANIZER are kept; Radicale does no scheduling, so nothing is sent.
4. **Backup destinations in M1:** a folder (a mounted share, or a synced Drive
   or Dropbox folder on a PC host) and Download in Settings. USB on the desk
   unit is M2.
5. **Backups are encrypted by default, with a recovery code.** The archive holds
   `secrets.key` beside `secrets.enc`, share, display and booking tokens, and
   the Signal token, and it lands on USB sticks and in Dropbox. A lost code makes
   that backup useless.
6. **A restore rotates the session secret,** which ends every session and MCP
   grant and switches every share off (already how the credential version
   works), **and lists the display tokens and booking links it brought back,**
   so the owner can switch off any deleted after the backup was taken.

#### A · Export

- A1 `GET /api/lists/{id}/export.ics` and `/api/calendars/{id}/export.ics`
  from a collection GET on Radicale, which merges the collection into one
  VCALENDAR with each VTIMEZONE once (S). Not from the items cache, which
  silently drops resources sync skipped, and not under the service lock for
  the whole GET. Note for the test: two different definitions sharing one TZID
  export only the first. **Done:** a series with EXDATE and an override in two
  time zones exports as one VCALENDAR with each TZID once and the same
  occurrences.
- A2 `GET /api/export.zip`: one `.ics` per collection with safe unique names,
  plus `app-data.json`, built with stdlib `zipfile` into a temp file (M).
  **Done:** a test with two lists of the same name and a `/` in a name.
- A3 A "Your data" section in Settings with plain `<a href download>` links (M).
- A4 Android binary save: a bridge call `saveUrl(path, name, mime)` that has the
  host fetch the same-origin URL with the WebView's cookie and stream it into
  the chosen file (M). Today's bridge is text only, JSON only, 512 K characters,
  and the download listener sends http(s) URLs to the external browser, which
  has no session. Can wait for M2: M1's done criterion does not need it.
- A5 Check what WebView2 and WebKitGTK do with a download; add a save-dialog
  handler only where the default is not usable (S to M). Stays in M1: desktop
  users who connect to a server export too.

#### B · Import

- B1 `ical/importer.py` (M+). Accepts an `.ics` or a zip of them, with caps on
  entries, size and components; groups by UID so a master and its
  RECURRENCE-ID overrides stay one resource; copies only referenced VTIMEZONEs;
  drops METHOD and X-WR-*; mints a UID where one is missing; flags overrides with
  no master and rules `recur.py`'s pathological-rule guard refuses. A file with
  both events and tasks needs a calendar and a list. **Done:** anonymised
  Google, Apple and Outlook exports split as expected and expand to the
  occurrence lists taken from the source apps (not Smylte's own expansion).
  Someone has to produce those fixtures.
- B2 `engine.import_resources(collection_href, resources)` (M, plus S).
  Looks up (collection, UID) in the cache first; PUTs new resources with
  `If-None-Match: *`; maps Radicale's 409 `no-uid-conflict` to "duplicate (not
  cached)"; replaces at the cached href with `If-Match` when asked; works in
  chunks that release the service lock; then runs one sync of the collection.
  A failed resource goes in the report and never stops the batch. **Done:**
  importing twice creates nothing the second time, and the API answers during a
  2,000-event import on in-process Radicale (after M0 1.1 and 5.1).
- B3 `POST /api/import/preview` and `POST /api/import`, reading the raw body
  (no multipart) with a 25 MiB cap on these two paths only; `limits.py` needs a
  per-path option (M). The commit answers 202 and reports status, because a
  large import behind the Cloudflare tunnel could pass its origin timeout.
- B4 The Import button and preview dialog (target or new calendar, counts,
  duplicates, warnings) and a raw-body helper in `api.ts` (M). The Android
  file chooser needs `text/calendar` and `application/zip` in `accept` (S).

#### C · Backup

- C1 `backup.py` (M). In this order: take Radicale's storage read lock
  (`.Radicale.lock`, which also works across processes), copy the collection
  tree without `.Radicale.cache`, `VACUUM INTO` the DB on a second connection,
  release the lock, then add the secrets, session secret, config and a manifest
  (format version, app version, time, SHA-256 per file). The order keeps the
  DB's items a subset of the collections, so the first sync after a restore
  deletes nothing. Write to a temp file and rename into place. **Done:** with a
  writer running, the archive passes `integrity_check` and its hashes match.
- C2 Encryption with a recovery code, using `cryptography` (already a
  dependency) (M). `AESGCM` is one-shot, so stream with chunked framing, and have
  restore decrypt to a temp file and verify before using it.
- C3 A fourth background loop in the app's lifespan, cancelled and awaited at
  shutdown (M). Runs 24 h after the last success rather than at a set hour (the
  wall-clock rules fail silently without a home time zone), keeps the last N,
  and refuses a destination without its `.smylte-backup` marker, so an
  unmounted stick fails instead of filling the SD card.
- C4 `GET /api/backup/status`, `POST /api/backup/run` (202), the destination
  setting and `GET /api/backup/download`; publishes `backup_updated`, which
  `App.tsx` must route (an unknown event falls through to a full resync) (S).
  Optional: a stale-backup notifier rule, like `sync_stalled`.
- C5 Where backups may go (S to M): fixed allowed roots in M0's systemd unit
  (`ProtectSystem=strict` and `ProtectHome=read-only` otherwise block them),
  which also decides whether a Dropbox folder under `/home` works on a Linux PC.

#### D · Restore

- D1 `smylted restore ARCHIVE --data-dir DIR` (M). Empty directories only;
  refuses a newer format, bad hashes or a wrong recovery code; writes 0600;
  rotates the session secret; records `restored_at`; lists the display tokens
  and booking links it brought back. Needs M0 2.3 and 4.2. **Done:** back up A,
  restore into an empty B and start it: the old password logs in, an old session
  gets 401, every share is off, sidecar row counts match, and the first sync
  deletes nothing.
- D2 On the first sweep after `restored_at`, record whatever is pending as
  delivered without sending it (S). Setting `_last_swept` is not enough: the
  booking rule has its own 24 h floor and ignores it.
- D3 Update the backup section of `docs/DEPLOY.md` after M0 7.1 rewrites it
  (S). Back up the whole DB file, never a list of tables: both existing lists
  miss `meta`, `revoked_sessions` and `oauth_*`.
- D4 Restore onto a second, clean machine (manual), which needs M0 4.2, 4.3 and
  3.5 to install it.

#### E · Settings

- E1 "Your data" shows the last backup (time, size, destination, error), Back
  up now, Download backup, the destination and the recovery code (M). Needs C4,
  C2, and A4 for Android.

#### Out of M1

USB backups on the desk unit (M2), restore from the first-run screen (M2/M3),
converting alarms to Smylte reminders (after M2's reminder channel), CSV, fuzzy
duplicate matching, importing `app-data.json`, and Drive or S3 targets.

### Settings and Home (early track, about 4 to 6 weeks)

Approved 2026-12-07. Needs no hosting PC and no unit, so it runs alongside M1
and M2 and lands before M2b F6. Doing it first means M1 E1, M2a A3 and M2b D6
put their new rows in the right place.

**Done when** nothing an ordinary person needs is set only in the environment,
and Home shows a sync error with Signal off.

#### Settings

- S1 Sort every row (about 90, in 11 sections) into asked at first run,
  everyday, advanced, or delete (L). Each section gets an Advanced fold;
  Email's on/off switch moves to the top (today it is under Advanced,
  `MailSection.tsx`); Signal becomes an integration, not a section, and gets
  its URL in the UI (`SMYLTE_SIGNAL_URL` has none). Most of the delete bucket is
  environment variables M0 already removes. The notification rules are renamed
  Reminders when M2a E lands, not before. **Done:** no `SMYLTE_` in the i18n
  files; the placeholder copy reserved for the owner (`docs/copy-todo.md`) is
  left alone.
- S2 About shows the server and client versions (S). Its Update button comes
  with M2b D3 and M3 B4. **Done:** the version shown matches `/healthz`.
- S3 Operator settings (public URL, MCP, CSP), which M0 2.7 moves to a file,
  get write routes and a supervised restart (M). Then a last pass places the
  Your data, Devices, Updates and This computer sections as they land.

#### Home: what needs me?

- H1 `GET /api/attention` and an SSE `attention_updated` event, routed in
  `App.tsx` so it does not trigger a full resync (M). Reports sync errors past
  sync_stalled's threshold (`sync_health` also returns passing ones), the mail
  scanner's error, and bookings since a new `bookings_seen_at`. Backup, relay,
  update and setup status join as those land; M2b F6 reads from it. Needed
  because "new booking" and "sync stalled" are on by default but silent and
  sent only through Signal, so a host without Signal tells nobody.
- H2 A `needs_me` module (L): broken things first (sync, mail, server, relay,
  backup, update), then decisions (top 3 email suggestions and a count; overdue
  tasks past the threshold, each with Due today, a date, or Park), then new
  bookings, then the setup checklist until done. Every item clears without
  leaving Home. TodayView's triage rule moves into shared code with its
  add-to-plan write, so Due today behaves the same on both tabs.
- H3 A new default layout: needs_me, then upcoming and the mini calendar (S to
  M). `overdue` and `suggested` stay available, off the default only: merging
  them would hide tasks a few days late, and keeping them means an older server
  never refuses a layout. The server accepts and drops kinds it does not know,
  so a newer app never gets a 422 from an older unit. Port the tests that pin
  `today` and `overdue`; the backlog ones are marked regressions.

### M2 · Reach, and the desk unit

Split in two (approved 2026-12-06): about 27 to 35 person-weeks together.
M2b's software can run alongside M2a, but M2b cannot be done before M2a's
parts A and B: phones refuse plain http, so nothing pairs with a unit until the
relay and certificates work.

#### M2 decisions (approved 2026-12-06)

1. **Split M2** into M2a (reach: devices, relay, reminders; no hardware needed)
   and M2b (the unit: hardware, image, updates, first run).
2. **Updates are full-image A/B with RAUC and the Pi's trial boot (tryboot).**
   RAUC's keyring accepts owner certificates, which covers modding. Not Mender
   (needs an update server), not app-only slots (the OS would never update).
3. **Storage: measure the SD card's daily writes first, then plan NVMe and an
   RTC battery in a Rev F.** The software stays independent of the storage type.
   Rev F is its own hardware project, not M2 work.
4. **Reminders: Android notifications scheduled on the phone.** No third-party
   account, nothing outbound from the unit, and they fire while the unit is
   offline. iPhones get no Smylte reminders in v1 except VALARMs in events
   synced over a DAV app password. Event-driven rules (new booking, sync
   stalled, booking link broken) cannot be computed ahead, so they stay
   Signal-only or the phone polls every 15 minutes.
5. **Wi-Fi setup is a hotspot with a Wi-Fi QR code on the panel.** It works from
   any phone without the app; Bluetooth would need app code, and Safari has no
   Web Bluetooth.
6. **Relay: SniTun on one small VPS, DNS at a provider with an API.** frp is the
   fallback if SniTun's licence or its handling of client addresses fails.
7. **TLS ends in a separate relay service on the unit,** so the certificate
   keys and internet access stay outside smylted's loopback-only sandbox.
8. **A password change signs out all other devices, ticked by default.** Keeping
   them would reopen what `docs/AUDIT.md` recorded and `cv` closed: anyone with
   the password could pair a phone and survive the documented incident response.
9. **The snapshot before an update is unencrypted, root-only and stays on the
   unit** until the update is kept, because the updater cannot ask for the
   recovery code.
10. **The Pico 2 W client is a reference design, not a product.** It is not in
    Rev E, has no update path, and with Waveshare's driver is a GPL combined
    work.
11. **New dependency: `segno`**, to draw QR codes (Pillow is the only imaging
    dependency today).

### M2a · Reach (XL, about 11 to 14 weeks)

**Done when** a phone on mobile data pairs from a QR code, revoking it signs it
out within seconds, and a reminder arrives with signal-bot off. Needs M0 2.1
(plus a loopback listener for the relay), 2.2, 2.3, 2.5, 2.7, 3.1 and 3.2. Parts A, B and
E run in parallel.

#### A · Devices and pairing

- A1 A `devices` table (user_id, name, token hash, last seen, revoked) and
  device-bound sessions (L). The Android and desktop apps run the SPA in a
  WebView on a cookie, and its live stream (`new EventSource('/api/events')`)
  cannot send an Authorization header, so a device token is traded for a session
  carrying a device id. `session_claims` (`auth.py`), the SSE re-check and
  `mcp/routes.py` reject a revoked device; revocation can use the in-memory set
  that `jti` uses. **Done:** revoking closes the device's open stream and its
  reconnect gets 401, within 15 s.
- A2 Pairing codes: single-use, 5 minutes, stored hashed, `POST /api/pair`
  throttled like login (M). The QR code is `https://<host>/pair#<code>`; the
  same link pairs a browser. A paired device's session has its own lifetime,
  not the 7-day session TTL.
- A3 A Devices section in Settings: the list, Revoke, "Pair a phone" with a QR
  code, and creating DAV app passwords in the app (M0 2.5 is CLI only), modelled
  on `ConnectionsSection.tsx` (M + M).
- A4 Android stores a device token and never the password (`Session.kt`,
  `Settings.kt`, `AndroidManifest.xml`) (L). An unverified App Link opens the
  browser on Android 12 and later, and from-source or self-signed installs can
  never verify, so add a `smylte://` scheme or an "Open in app" button on the
  pair page. **Done:** scanning the QR code pairs the app, and no password is
  left on the phone.
- A5 The desktop clients do the same: a device token, not the password
  (`Session.cs`, `Settings.cs`) (M to L). Moved from M3, so a lost laptop can be
  revoked. **Done:** revoking the desktop signs it out.

#### B · Relay and certificates

- B1 **Spike:** a SniTun server on a VPS and the client on a development Pi
  (M). Check SniTun's licence and whether it can pass the client address.
  **Done:** the web app, an SSE stream held for an hour and a 2,000-item REPORT
  all work through it.
- B2 A name service in a new `relay/` folder (L+): opaque names per install key,
  the `_acme-challenge` TXT record for that name only, and the SniTun tokens.
  **Done:** a unit gets a Let's Encrypt certificate from a CSR made on the unit.
- B3 `smylte-relay.service` on the unit: the relay client, certificate renewal,
  TLS, and requests passed to smylted over loopback TCP with a per-install
  secret header that carries the client's address (L). smylted trusts
  forwarded addresses only with that header, which amends M0 3.1. Not a unix
  socket: asyncio cannot serve one on Windows, and M3 runs this on PCs.
  **Done:** no certificate warning on mobile data, and the login limit counts
  the phone's address, not the relay's.
- B4 The public URL from the claimed name (M0 2.7), HSTS, and a `__Host-`
  cookie name on https only (M). The desktop LocalServer strips `Secure` and
  re-scopes the cookie to localhost, and the name `smylte_session` is
  hard-coded in Android's `Session.kt`, `mcp/routes.py`, `LocalServer.cs` and
  `dev/smoke_api.py`, so all of those change. Must land before any MCP client
  connects through the relay name: changing the public URL voids every OAuth
  token (`mcp/oauth.py`).
- B5 Hosting, monitoring and per-name limits for the relay (M); submit the
  domain to the Public Suffix List, so units cannot set cookies for each other
  and Let's Encrypt limits apply per unit. Its acceptance is not a done check:
  a third party controls the timing. Certificate Transparency still lists every
  unit name, so expect each unit's public routes to be scanned.

#### E · Reminders

- E2 `GET /api/reminders/upcoming?hours=48`, the time-based rules worked out
  ahead (M to L: about 15 rules).
- E3 Android: notification permission, a JobScheduler job that fetches with the
  device session, exact alarms, a boot receiver, and a re-check when each alarm
  fires (L). Framework APIs, not WorkManager: the app has no AndroidX by design
  (`android/build.gradle.kts`, `docs/DESIGN.md`). Needs A4. **Done:** a reminder
  fires on a locked, offline phone, and after a reboot.

A second server-side sender (and the `Notifier` interface for it) waits until a
second server-side channel exists. Converting imported VALARMs comes after E3.

### M2b · The unit (XL, about 17 to 22 weeks, not counting Rev F)

**Done when** a unit flashed from a CI image joins Wi-Fi from a phone, pairs
from its panel, updates itself, rolls back a bad update and backs up to USB,
with no terminal. Needs M0 1.x, 2.1, 2.4, 3.5 and 4.1 to 4.3; M1 C1, C3, C5
and D1; and M2a parts A and B. Part C and D2 start on day one.

Rev E today: a Pi 5 with a microSD card only (it comes out with the rear plate
off), one USB 3.0 port at the back, no RTC battery, a 7.5" 800x480 1-bit
e-paper panel on a Waveshare HAT, and one key wired to the Pi's power pads. No
firmware has run on the hardware yet.

#### C · Hardware

- C1 Run the 22 tests in `hardware/desk-unit-g2/rev-e/hardware-tests.md`,
  including test 11 (the key's hardware power-cut timing) (M). Tests 10 and 13
  assume Raspberry Pi OS Lite and `panel-setup.sh`, so repeat them on the D1
  image.
- C2 Measure the SD card's writes per day and record the storage decision (S).
  A USB SSD is not an option without giving up the one USB port to backups.

#### D · Image and updates

- D1 A CI job builds a Pi image from the wheel, in a new `image/` folder:
  read-only A/B root partitions, a data partition, the journal in memory, no SSH
  (XL). Its layout depends on C2. **Done:** a freshly flashed unit shows the
  setup screen on its panel.
- D2 **Spike:** RAUC with tryboot on a Pi 5 (M). **Done:** a trial boot never
  confirmed falls back to the old slot.
- D3 The updater (L): check the signature against the official key and any
  owner-enrolled keys, stop smylted, take a snapshot (M1 C1) of the stopped
  data so nothing written in between is lost, write the other slot, check
  `/healthz` and the panel, then keep it or fall back and copy the snapshot
  back. A rollback copies files; it is not M1's restore, which rotates sessions
  and turns shares off (amended 2026-12-07). Runs on a timer from a
  hosted channel, rolled out in stages, with a project-side halt switch; the
  key's "Update?" runs it too. Replaces `smylte-panel-update.sh`, which finds a
  git checkout and stops working at M0 3.5. **Done:** a failing bundle goes back
  to the old slot with "Update failed" on the glass; an unsigned one is refused.
- D4 Sign bundles on `v*` tags in a restricted CI environment, as the
  `android-signing` job does (M). **Done:** the build job never sees the key.
- D6 Settings to turn auto-update off and enrol the owner's own key, and a
  "run your own build" guide (M). **Done:** a bundle signed with the owner's
  key installs.
- D7 USB backups (M): a stick with the `.smylte-backup` marker mounts into M1
  C5's backup folder, and Settings offers "Use this stick for backups?", which
  writes the marker. **Done:** an unmarked stick is refused until confirmed.
- D8 A source archive and licence notices for everything in the image (L): it
  carries GPLv3 software (Radicale runs inside smylted), so section 6's
  installation-information rule applies whoever wrote the rest.
- D9 Recovery when both slots fail or the card dies: a USB or network recovery
  boot (M to L).
- D10 Web app version skew (M): the Android and desktop apps download the SPA
  from GitHub's `desktop-latest`, so after a rollback, with auto-update off or
  on an owner's build, a newer SPA talks to an older API. Load the SPA from the
  paired unit (M0 2.6 ships it) or check its version.

(D5, the schema version, moved to M0 4.4.)

#### F · First run

- F1 On first boot a root service creates the unit's own display and stores its
  token in `/etc/credstore` before any user exists (M). Today a missing token
  stops the panel with no restart, and logind then ignores the key. **Done:** a
  fresh unit shows a screen within 2 minutes.
- F2 QR and status screens: Wi-Fi setup, pair, no network, no server, relay
  down (M), with `segno`. Today's screens are eight fixed text kinds
  (`display/frame.py`). Pairing and setup screens are served only to a loopback
  peer with no forwarded headers, never through the public display URL, which
  anyone holding it can read. "No server" needs a fallback built into the panel
  client, since screens are server-rendered and a fresh unit has none cached.
  **Done:** a phone reads the QR code from 50 cm.
- F3 `smylte-wifi-setup.service` on NetworkManager (L): with no known network,
  a WPA2 hotspot shown as a Wi-Fi QR code, a captive page that takes the home
  network, and the result on the glass. **Done:** a phone without the app joins
  the unit to Wi-Fi; a wrong password shows on the glass and the hotspot
  returns.
- F4 First run on the phone (L): the setup code (M0 2.4) rides in the pairing QR
  code, then password, time zone, reminders, backup stick, and import or restore
  from a backup; it shows the recovery code (M1 decision 5). Built as SPA
  screens that work on any host, not only the unit, so M3 D2 reuses them.
- F5 Menus on the one key: Wi-Fi setup, password reset with a code on the
  glass, factory reset (M). Every hold stays shorter than the power cut measured
  in C1. A factory reset wipes the data partition through a root helper and
  rotates the install key and name, so the old owner's booking and share links
  stop reaching the unit.
- F6 A status page and a status screen on the glass (running, last sync, last
  backup, relay, update), read from `/api/attention`, and a "finish setting
  up" item in Home's needs-me module (both from the Settings and Home track)
  (M).
  **Done:** unplugging the router shows within 5 minutes.
- F7 Small but needed: a clock floor for an offline first boot (saved clock or
  build time; then Wi-Fi, NTP, relay in that order), and a restore that lists or
  revokes the devices it brings back, as M1 does for displays and booking links.

### M3 · Hosting on a desktop PC (XL, about 16 to 26 weeks)

**Done when** a clean Windows 11 PC with no Python, and a stock Ubuntu 24.04
desktop, pass this: download the signed client, choose "Run Smylte on this
computer", answer the first-run questions, pair a phone from a QR code on the
screen, close the window and reboot. The server comes back at sign-in with no
window, the phone works on mobile data, a backup has been written, Quit stops
the server, an update that fails its health check rolls back, and nobody opened
a terminal.

Settings and Home are not here: they are their own early track. The calendar
time is set by M2b F4 (first-run screens) and the M2a relay, not by M3's own
work.

#### M3 decisions (approved 2026-12-07)

1. **A tray app in the user's own session, not a Windows service.** No admin
   rights, and DPAPI keeps the saved secrets per user as it does now.
2. **The server ships with its own pinned Python, as a separate download that
   only hosting PCs fetch.** python.org's embeddable package on Windows,
   python-build-standalone on Linux (Debian 12's Python is older than the 3.12
   `backend/pyproject.toml` needs). Not PyInstaller or Nuitka: Radicale loads
   its plugins by name, and anti-virus flags frozen exes.
3. **Linux: run in the background and start at login whether or not there is a
   tray.** A tray icon where a StatusNotifierWatcher exists; elsewhere (stock
   GNOME) one notification, and status on Home. The Linux tray icon (C4) is the
   first thing to cut to after v1.
4. **Keep-awake only while hosting on mains power.** Never on battery, never
   keeps the screen on, never overrides closing the lid. Laptops are supported,
   with a warning at setup.
5. **The server listens on 127.0.0.1 only, on a free port.** No firewall
   prompt; going direct on the home network is after v1.
6. **No installer in v1.** The client copies itself to a fixed place, has an
   uninstall in Settings, and Linux gets a way to start without a terminal.
7. **Code signing: Azure Artifact Signing, as an individual in the US (dba
   Ornery Labs) first, as the company once it is registered.** Checked 2026-12-07 against Microsoft Learn and the
   vendors' pages:
   - Azure Artifact Signing (formerly Trusted Signing): US$9.99 a month, 5,000
     signatures. Individuals qualify only in the US or Canada; organisations in
     the US, Canada, EU, UK, Australia, New Zealand, Japan, South Korea,
     Singapore, Switzerland, Norway and Israel. The owner is in the US, so
     this is the choice for both stages.
   - Certum's open-source certificate: EUR 25 to 69 a year, individuals only,
     revoked if the software is "distributed commercially". Not used.
   - SignPath Foundation: free, but signs as "SignPath Foundation". Not used.
   - EV certificates have not skipped SmartScreen since 2024; not worth it.

   Expect SmartScreen reputation to start again when the signer changes from
   the individual to the company, and expect an individual certificate to show
   the legal name, not the dba (both inferred; F1 checks them).
8. **Server data lives in a fixed folder, never the folder the user picks**
   (amends M0 2.1).
9. **The desktop's device token moves to M2a (A5), and desktop downloads stay
   in M1 (A5).**

#### Folders on a hosting PC

`<data home>` is `%LOCALAPPDATA%` on Windows and `$XDG_DATA_HOME` (usually
`~/.local/share`) on Linux. Under `<data home>/Smylte`: `bin/` the client,
`server/` the bundle (`server.old/` during an update), `data/` the server's
data. The client's own `web/` and `profile/` stay where they are. The
DataFolder setting no longer decides where server data goes: today it
defaults to the same path M0 2.1 gave the server, which would put the live
database beside the browser profile, or in Dropbox if the user picked Dropbox.

#### A · Server bundle

- A1 **Spike:** a bundle per OS from the M0 wheel, binary wheels only, hashes
  pinned (M). All dependencies, Radicale and a2wsgi included, have Windows
  wheels. Test Smart App Control: the Windows wheels hold 26 native DLLs and
  none is signed. **Done:** `/healthz` and a signed-in PROPFIND answer on clean
  VMs, with size, cold start and Defender's first scan recorded, and whether
  SAC blocks unsigned DLLs.
- A2 smylted on Windows (M). Windows has no SIGTERM, so it stops cleanly when
  its stdin closes. The `nt` branch of `mail/secrets.py` refuses a key outside
  the user profile (today it checks nothing). A lock on the data dir, so two
  servers never share one. A Host allowlist, so a web page in the user's own
  browser cannot reach 127.0.0.1 by DNS rebinding. Needs M0 5.2. **Done:**
  stopping it on Windows runs the lifespan shutdown.
- A3 Release jobs for the bundles (M), keyed on the wheel's inputs (backend
  and frontend, not tests) plus the Python pin, published from `v*` tags and
  signed with the unit's update key (M2b D4), not the rolling `desktop-latest`.
  **Done:** a push that changes nothing in the wheel does not republish.
- A4 Licence notices and a source offer in the bundle (Radicale is GPL),
  shared with M0 7.1 and M2b D8 (S).

#### B · Supervisor (shared C#)

- B1 `Settings.cs` gets HostServer, AutoStart and KeepAwake; `IsConfigured`
  accepts host mode with no ServerUrl (S). New bools need no migration.
- B2 `ServerSupervisor.cs`, linked into the Linux and Tests projects (L).
  Starts the bundle by absolute path on a free port (8080 preferred) with
  `--data-dir`, holds its stdin open as a lifeline, checks `/healthz` and the
  version, keeps a rotated log, restarts with backoff, stops by closing stdin
  then killing, and on Windows puts the child in a Job Object. Watches sleep
  and resume (PowerModeChanged, logind PrepareForSleep) so a night's suspend
  does not count as crashes. **Done:** killing the client ends the server
  within 5 s; a suspend and resume leaves it running.
- B3 Start the supervisor before LocalServer and serve the bundle's own `web/`
  instead of downloading `smylte-web.zip`, so the host never has M2b D10's
  version skew (M). After C1. **Done:** it works with GitHub blocked.
- B4 Updates (L): check the bundle's signature, unpack beside the old copy,
  stop the server, copy `data/`, swap, start, health-check; on failure swap back
  and copy the data back. Not M1's restore, which rotates sessions and turns
  shares off. Checks on a timer while the window is closed, and restarts client
  and server together. **Done:** a bad bundle leaves the old server running on
  an unchanged database.

#### C · Lifetime, presence, power

- C1 The client copies itself to `<data home>/Smylte/bin` on first run (M),
  before anything writes a start-at-login link. **Done:** deleting the download
  breaks nothing.
- C2 Windows (L): an ApplicationContext owns the tray icon (Open, status, Quit)
  and the supervisor; the window and its WebView2 exist only while open; a
  `--background` flag; a second launch shows the running copy instead of
  exiting silently; a one-time "still running in the tray" notice. **Done:**
  with the window closed the server answers, and the Start menu reopens it.
- C3 Windows start at login: a Startup-folder link through `ShellShortcut.cs`
  (S).
- C4 Linux: `Hold()` while hosting, closing the window leaves the supervisor
  running, `--background`, and an autostart entry (M).
- C5 Linux tray icon: StatusNotifierItem over D-Bus, only where a watcher
  exists, otherwise one notification (M to L). Cut first if time runs short.
  **Done:** the icon shows on KDE and on Ubuntu.
- C6 Keep-awake: PowerSetRequest on Windows, a logind inhibitor on Linux, only
  while hosting on mains (M). Check Modern Standby keeps the network.
  **Done:** `powercfg /requests` and `systemd-inhibit --list` show Smylte on
  mains only.
- C7 A "This computer" section in Settings: status, log, start at login,
  keep-awake, Stop hosting (keeps the data) (M). The bridge routes need a
  per-launch secret: LocalServer today trusts any local process by design.
- C8 Uninstall from Settings: client, bundle, start-at-login entries,
  inhibitors, and keep or delete the data (S to M).

#### D · Install and first run

- D1 Setup asks one question: run Smylte here, or connect to one with a
  pairing link (M). "Run here" downloads the bundle with progress, verifies it,
  and handles being offline.
- D2 M2b F4's first-run screens, given the supervisor's setup code; a backup
  folder through a native folder picker instead of a USB stick; restore from a
  backup offered; it ends at "Pair a phone" (M). **Done:** a clean VM gets to a
  paired phone.
- D3 Linux without a terminal (M): Files on Ubuntu 24.04 can switch on
  "Executable as Program" and launch the binary (checked in Nautilus 46.4's
  source), so test that plus C1's self-install; if it fails, a package format.
  Also test the WebKitGTK sandbox: Ubuntu 24.04 restricts unprivileged user
  namespaces by default and ships no bubblewrap profile, which may stop a
  downloaded client's web view from starting (untested).

#### E · Reach

- E1 Run M2a B3's relay client from the bundle as a second child (L): create
  the install key, claim the name, ACME and renewal, the certificate key stored
  per user. **Done:** a phone on mobile data connects with no warning.

#### F · Signing

- F1 Pass Azure Artifact Signing's identity validation as an individual (S of work, weeks of waiting: start now); check the name shown on the
  certificate. Repeat for the company once it is registered (S).
- F2 A `sign-windows` job in an environment restricted to main, for builds
  that publish (M to L). Work out whether a build publishes in an earlier job.
  If A1 finds SAC blocks unsigned DLLs, it signs every bundled DLL too, which
  counts against the signing quota. **Done:** a valid Authenticode signature,
  and the updater's digest check passes.
- F3 Remove "unsigned" from the csproj and the README (S).

#### Order

F1, C1 and A1 start first. A2 after M0 5.2; A3 after A1. B1 and B2 against a
fake child, then C2 → B3 → B4. D2 waits for M2b F4; E1 for M2a B2, B3 and B5.
C5 and C8 last.

### Shipping units (stub, 2026-12-07)

After v1, before a stranger can buy a unit. Not broken down yet: do that when
M2b is nearly done. It is here now because some items wait on other people for
weeks or months, so they start during M2b. Lead times below are not yet
checked.

- **Compliance for a device with a radio,** starting with the US (FCC):
  whether the Pi 5's own approvals carry over to a unit in our case, what the
  unit itself still needs (unintentional emissions, labelling), and the cost
  and lead time of a test lab. Other markets later.
- **The relay as a service:** who pays, who is on call, uptime and status
  page, what happens to units if Ornery Labs stops running it (the owner can
  still use it at home; the docs say how).
- **Rev F,** if M2b C2's measurement calls for it.
- **The desk unit as a front end for Google or Apple calendars,** placed
  "after v1, before units ship".
- **Desk unit polish,** from the written list.
- **Packaging, returns and warranty, and support:** where people ask for help,
  and how a unit is replaced or wiped when it comes back.
- **The company:** registration, so signing (M3 F1), the relay's domain and
  sales all move from the individual to Ornery Labs.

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
| clean up settings | Settings and Home track; M3 adds This computer |
| easy one click updates | M0 (releases), M2b (unit), M3 (desktop) |
| first-time setup flow | M2b F3 and F4 (Wi-Fi, pairing, questions), M3 (desktop) |
| import from Google, Apple and Outlook, plus export | M1 |
| local storage on devices when the home computer sleeps | after v1 |
| revoke a paired device | M2a A1 and A3 |
| simple way to set up Signal or Telegram | M2a E (Android reminders); Telegram after v1 |
| pair a device without a website | M2a A2 to A4, M2b F2 |

Other ideas (2026-12-06):

| Idea | Where |
|---|---|
| desk unit as a front end for Google or Apple calendars | Shipping units; read-only subscription links first |
| guided first run instead of Settings | M2b F4; M3 D2 reuses it |
| what the Home tab is for | Settings and Home track ("what needs me?"); M2b F6 adds the setup checklist |
| desk unit polish | M2b (status and errors on the glass); the rest in Shipping units, from a written list |
| easy firmware and display updates | M2b D3 |
| owners can run modified software | M2b D6 and D8 |
| calendar scrolling since the drawings | done 2026-12-06: the month fits the window by default |

Added here, not in the list: reaching the server from outside the home (the
relay), Wi-Fi setup for the unit, password reset, a status page, versioned
releases, unattended updates with rollback, and storage that lasts.

## Open questions

- Whether event-driven reminders (bookings, sync stalled) stay Signal-only or
  the phone polls for them.
- The storage decision after M2b C2's measurement, and whether Rev F happens.
- How the relay is paid for and run (its uptime is now part of the product).
