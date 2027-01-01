# Spool cloud database

Versioned cloud migrations and rollback-only SQL tests. Room remains the app's
source of data. Automatic account-scoped uploads and downloads are connected.
Conflict review and account-scoped Recovery are available from Account. Recovery
creates new copies from versions retained on this device. Individual saved copies
can be removed from Recovery on this installation; no automatic expiry is enabled.

## Schema and access

- `inventory_spools` stores account ID + spool UUID, inventory fields, server
  timestamps/revision and soft-deletion metadata.
- `inventory_usage_logs` stores account ID + history UUID and a composite foreign
  key to a spool in the same account. Device-local integer IDs are never uploaded.
- `inventory_tombstones` stores server-created deletion snapshots with a 30-day
  recovery window. No automatic purge is enabled.
- `spool_private.inventory_upload_receipts` stores a SHA-256 request fingerprint
  and the original response, keyed by account and immutable batch ID.

Authenticated requests can read their own public rows through RLS. Direct client
inserts, updates and hard deletions are revoked. All inventory writes go through
`upload_inventory_batch`, which checks the JWT subject against the expected owner,
serializes same-account writes and checks the last acknowledged spool revision.
The spool and related history changes apply in one transaction. A revision mismatch
or deleted UUID returns a conflict snapshot without overwriting cloud data. Every
successful/conflicting batch gets a receipt: retries return the original response,
and reusing a batch ID for different content is rejected.

The upload function is security definer with an empty search path and explicit
account predicates on every data lookup/write. Only authenticated users have
execution permission. Its helpers and receipts live in the unexposed
`spool_private` schema with no client access. Deletion triggers capture snapshots
and soft-delete live child history atomically. Clients cannot change identities,
forge server metadata, modify recovery snapshots or resurrect deleted UUIDs.
Deleting an auth account cascades only that account's data and receipts.

No database password, management token, service-role key or user session belongs
in this directory or the mobile app.

## Migrations and verification

Both migrations are deployed to Spool with matching Supabase migration history:

- `20261028012227_inventory.sql`: inventory/history/recovery tables and RLS.
- `20261028014401_inventory_upload.sql`: upload RPC, receipts and RPC-only writes.

Use a new migration for later changes; do not rerun these on a migrated database.
Apply migrations transactionally. Files include outer transaction boundaries for
manual execution; omit those when using the Supabase migration API, which manages
the transaction and history entry.

Run each test as an administrator against a Supabase database with both migrations
installed:

```sh
psql "$SPOOL_DATABASE_URL" -v ON_ERROR_STOP=1 -f supabase/tests/inventory_access.sql
psql "$SPOOL_DATABASE_URL" -v ON_ERROR_STOP=1 -f supabase/tests/inventory_upload.sql
```

Keep credentials in an environment variable or password manager, never in source
control or terminal output. Each test creates two synthetic auth users inside a
transaction, exercises real authenticated/anonymous roles with JWT subjects and
rolls everything back. Fixture ID collisions fail instead of touching existing
users. The final PASS result appears only if all assertions succeed. These are
plain SQL tests, not pgTAP tests; they do not need a local Docker stack.

The upload migration was rehearsed with both suites in rolled-back transactions
before deployment. Public REST endpoints are also checked without a user session.
No real-account inventory is uploaded or modified by these tests.

## Automatic uploads

Koin starts `InventoryUploadCoordinator` at application initialization. It observes
the current account's durable queue, schedules OS work, and enables in-process
uploads while the shared Compose lifecycle is resumed. New changes, reconnect
events, refreshed authentication, resume and manual retry wake foreground work.
Transient failures back off from 30 seconds to 5 minutes while the app is visible.
Network waits never block local saves.

Android uses unique WorkManager requests with a connected-network constraint and
exponential backoff. One-time work handles pending changes; 15-minute periodic
work covers process death and the final-enqueue race while a previous job finishes.
The OS decides execution timing. Work is bound to an account and session revision,
cancelled on account changes, and revalidated by the worker before uploading.
Stale persisted jobs cancel themselves instead of using the new account.
Each drain processes at most 20 aggregates or 90 seconds, leaving more work queued
for a later pass. Foreground and worker drains share a mutex.

The Account screen shows checking/uploading/waiting/error state, pending-operation
and conflicting-spool counts, and a retry button for uploadable work. Counts are
filtered to the displayed account. Sign-out with pending work explains that it
stays on the device and resumes only for the same account. Guest import explicitly
explains that imported data will upload when connected.

iOS compiles the shared foreground coordinator, but sign-in is still unavailable
and no iOS background task is registered. Do not promise iOS background execution.

The explicit `InventoryUploader.uploadNext(expectedScope)` remains the
one-aggregate protocol entry point. Guest scopes cannot upload. The transport
captures one account/token pair, uses a 30-second timeout and never logs
credentials, inventory or server bodies.

Room schema 20 stores immutable upload batches, their exact operation IDs and the
last acknowledged server revision per account/spool. Preparation is transactional.
Network waits never hold the inventory lock, so local saves remain available.
Edits made during an upload stay queued for the next batch. A lost response,
cancellation, restart or local acknowledgement failure reuses the original batch.
A valid server acknowledgement advances the local revision and removes only that
batch's acknowledged upserts in one transaction. Acknowledged deletion snapshots
remain stored locally and are excluded from subsequent uploads.

Conflicts persist the remote snapshot alongside the frozen local request and
pending operations. That spool stops uploading until explicit resolution; others
can continue. Switching accounts cancels the request and prevents local
acknowledgement under a different scope. A request already accepted by the server
can still commit for its original account; its receipt makes retry safe on return.

Requests allow at most 4 MiB of spool/history JSON and 10,000 changed history rows.
Larger aggregates are rejected and kept queued until a future safe splitting
protocol is available. Receipts and acknowledged deletion snapshots have no
automatic expiry.

## Downloads and restoration

Migration `20261028075451_inventory_pull` adds a private per-account transactional
counter and coalesced aggregate change feed. Counter updates serialize on the
account row until commit, avoiding gaps caused by timestamp/sequence allocation
before a transaction commits. Feed positions roll back with failed writes.
Existing live and soft-deleted aggregates are seeded without changing inventory.
No feed/tombstone pruning is enabled.

`pull_inventory(expected_owner, cursor)` requires an authenticated matching subject
and a nonnegative cursor. Only authenticated execution is granted; private tables
and trigger functions are inaccessible to mobile roles. A page contains one full
spool/history snapshot, its next position and whether more pages were visible.
Parent revisions make duplicate/replayed pages harmless. Deleted parents and
history remain available to offline devices. Missing records are never inferred
from a truncated history response: the SQL aggregates the complete history.

`InventoryDownloader` captures the active account/session scope, cancels when it
changes, and rechecks it before Room writes. The transport captures the matching
unexpired account/token pair, validates owner/UUID relationships, cursors,
revisions, unique history UUIDs and finite nonnegative values, and sanitizes errors.
The cursor, parent/history changes and base revision commit in one transaction.
Stable UUIDs map to existing local IDs or newly allocated device IDs. Global UUID
collisions with guests/other accounts fail safely without transferring data or
advancing the cursor.

Remote application temporarily suppresses that account's outbox triggers inside
the same transaction. The guard is removed before commit; rollback/process death
cannot leave capture disabled. Subsequent local edits queue normally and upload
against the pulled revision. Pending local writes/deletions and frozen batches
are never overwritten or acknowledged by downloads. A newer remote revision is
saved beside a frozen local request as a conflict; the cursor can continue to
other aggregates. Resolving a conflict remains a later user action.

The existing coordinator/Android worker runs uploads before downloads, so lost
upload replies are retried through their receipts before a pull can misclassify
them as conflicts. Each pass downloads at most 20 pages within the shared 90-second
budget; remaining work retries later. Resume, connection events and Sync now wake
work. Foreground polling checks every minute while idle; the existing 15-minute
Android periodic work checks for changes even without local pending edits.
Android controls background timing. iOS authentication/background tasks remain
unavailable, although shared code compiles.

## Conflict review and resolution

Migration `20261028134909_inventory_conflict_review` adds the authenticated,
read-only `get_inventory_snapshot(expected_owner, spool_uuid)` RPC. It verifies
`auth.uid()`, pins the empty search path, and revokes public/anonymous execution.
It returns the complete current aggregate, including deleted rows. Existing
revision/idempotency upload rules and write privileges are unchanged.

Account links to a shared conflict screen. Users can compare every spool field,
live/deleted print history, amounts, dates and failure flags, then confirm either
version. Opening, refreshing or cancelling a comparison does not modify inventory.
A fresh connection is required to review and confirm; ordinary inventory saves
continue offline. Both reviewed copies are retained locally and can be previewed from Account /
Recovery. Device-only removal is available; cloud purge is not.

`InventoryConflictResolver` refetches the cloud snapshot on confirmation and
requires it to match the reviewed version. An account/session switch cancels it.
Room then compares the complete reviewed local record, all history, every pending
operation and the frozen batch in one transaction. Changed versions require a new
review. Both copies, pending snapshots and the exact old frozen request are
archived in schema 21 before anything is replaced. Failure rolls back the archive,
queue, inventory, revision and outbox guard together. Migration 20-to-21 preserves
existing data, cursors, conflicts and batches.

Choosing cloud applies the complete reviewed snapshot without an outbox echo or
cursor jump. Choosing local against a live cloud spool creates a new conditional
batch based on the reviewed cloud revision. Its delta preserves common history,
adds/updates local history and deletes cloud-only live prints so the result matches
the selected whole version. A newer cloud edit conflicts normally rather than
being overwritten. Local spool deletion queues a conditional cloud deletion.

Deleted UUIDs are never resurrected. Keeping a local live spool after cloud deletion
creates a new spool and new history UUIDs. Keeping a local print deleted in the
cloud creates a new print UUID. The UI explains these consequences before
confirmation. Confirming two deleted versions creates no replacement. Receipts,
acknowledged deletion snapshots, tombstones and resolution archives are not pruned.
Existing 4-MiB/10,000-changed-history-row upload limits still apply; rejected work
remains queued and retained.

The comparison and confirmation state live in a ViewModel. Configuration changes
retain the active review. Process recreation restores only the selected spool and
refetches it; a confirmation is never replayed. Long histories use lazy rendering.

## Previous download verification

Step 8 passed 154 automated tests (one opt-in network probe skipped), Android debug
build, lint (zero errors, 56 existing warnings), and shared iOS simulator compilation.
Fourteen new real-Room download tests cover restoration, IDs/fields/history,
restart, deletions/stale replay, concurrent local edits, preserved conflicts,
account-switch cancellation, guest/other-account collisions, cursor-write rollback,
outbox suppression/re-enabling, pulled base revisions, bounded background restore,
and upload-receipt ordering. Migration coverage now includes versions 10 through
19, preserving current frozen batches, revisions, operation IDs and inventory.
Transport tests reject malformed/foreign responses and classify auth/network errors.
An entry-form regression test preserves stale drafts across recreation. The form
compares its original editable baseline before saving; a transactional compare
and update also rejects changes arriving between that check and the write.

All 27 pull SQL assertions passed in a rolled-back deployment rehearsal and again
against the deployed endpoint. Existing access/upload SQL suites also passed after
deployment, with all test fixtures rolled back. Anonymous public REST execution
returned HTTP 401 / PostgreSQL 42501. Existing inventory/tombstone fingerprints and
receipt count were unchanged; no real user session was extracted. A requested focused
Redmi Note 8 Pro pass also verified upgrade preservation, automatic restore into an
empty account, remote edits/deletions, reconnect, stale-draft rejection, conflict
preservation across restart/account switching, and no upload echoes. Remote writes
were simulated through the public upload RPC; two physical devices were not used.
Throwaway fixtures were cleaned up, with original 24 spools/31 logs unchanged,
pending/conflicts zero and network settings restored. A pre-existing currency
formatter defect (1.20 displayed as 1.19) was fixed using rounded integer cents
and rechecked on the phone. iOS runtime/full E2E were not tested.

## Conflict verification and next step

Step 9 passed 182 selected automated tests (one opt-in live probe skipped), Android
build/lint (zero errors, 56 existing warnings), and shared iOS compilation. Fifteen
new real-Room tests cover both choices, retained copies, conditional deltas,
concurrent local/cloud changes, account switching, deletion/copy semantics,
archive/apply/clone rollback, duplicate confirmation, restart and history beyond
the 100-operation queue inspection limit. Five ViewModel tests cover explicit
confirmation/cancel, stale/offline handling, process recreation and cancellation.
Three new transport tests run on Android and native, and migration tests now cover
versions 10 through 20 including persisted conflicts/cursors.

All 33 conflict SQL assertions passed in a rolled-back rehearsal and after
migration deployment. Existing access, upload and pull suites passed as well.
Anonymous snapshot RPC calls returned HTTP 401 / PostgreSQL 42501. Existing cloud
inventory/tombstone fingerprints and receipt count were unchanged; fixtures rolled
back. No real user token was extracted.

A requested focused Redmi Note 8 Pro pass verified schema 20-to-21 preservation,
comparison/cancel, stale-cloud rejection, both choices, deleted-print identity
replacement, a new copy of a remotely deleted spool, restoration of a locally
deleted spool, and accepting cloud deletion. A missing saved-state route serializer
caused a background/rotation crash during testing; it was fixed and covered by a
route roundtrip regression test. The corrected confirmation survived backgrounding
and landscape/portrait rotation. Test fixtures were cleaned up; original 24 spools
and 31 history rows and primary cloud inventory remained unchanged, with no pending
changes or conflicts. Six secondary-account resolution archives remain intentionally
retained on the device.

The Step 9 phone pass did not cover reliable Android process-death simulation,
iOS runtime, real two-device or full E2E tests. Recovery is implemented in Step 10
below; automatic expiry remains disabled.

## Local recovery (Step 10)

Account / Recovery lists the account's retained deleted spools and both versions
of each saved conflict resolution. Preview shows every spool field and every
print that will be copied. Explicit confirmation creates a new spool and fresh
history UUIDs, keeping the source, existing inventory, server tombstones, pull
cursor and original identities unchanged. Restoration works offline; normal
outbox triggers queue the new aggregate for the existing automatic uploader.
No additional server migration, credential or permission is required.

Room schema 22 adds private account-scoped deleted-version storage and restore
receipts. A BEFORE DELETE trigger captures a signed-in local spool and its whole
live history before cascade; remote-apply suppression prevents download echoes.
Deleted aggregates delivered by the existing pull RPC are cached in the same
cursor/application transaction, including empty-account restore. Repeated pages
keep the first retained deleted version. A failed capture aborts deletion, and a
failed restore rolls back its copy, receipt and queue. A receipt permits only one
restoration per saved version, even after restart or deleting the restored copy;
the latter deletion becomes a separate recoverable version.

Migration 21-to-22 preserves existing tables, inventory, outbox, conflicts and
cursors, backfilling retained local deletion payloads, including acknowledged
ones. Conflict archives remain in their existing table. Account and session scope
checks prevent reading or restoring another account's versions. Restore compares
the exact retained source and re-decodes the preview before writing. Only the
selected source ID persists across process recreation; confirmation is never
replayed. The Recovery route is covered by the actual navigation serializer test.

Recovery availability is limited to saved copies on the current device. Existing
phones do not reset their pull cursor, so remote deletions consumed before this
upgrade may be unavailable unless another retained copy exists. A new device
can cache deleted cloud aggregates as its initial download proceeds. Local saved
conflict copies and restore receipts are not themselves synchronized. Deleted
snapshots can include previously deleted prints; the preview and confirmation
explicitly state that every displayed print will be copied under a new identity.
Live conflict versions exclude prints already deleted in that version. No records
are automatically purged, regardless of advisory server expiry metadata.

Verification: 141 selected tests passed (66 data/native, 14 database/native,
61 shared Android host), including 18 new recovery/migration/ViewModel cases.
Android build, shared iOS compilation and lint passed (zero errors, 56 existing
warnings). Migration preservation covers versions 10 through 21; all previous
schema entity definitions remain unchanged in version 22.

Focused Android phone checks (28-29 October 2026) passed upgrade preservation
(exactly 24 existing spools and 31 prints), preview/cancel, confirmation rotation,
account/guest isolation, restoring a cloud conflict version as a fresh copy with
all six prints, automatic upload verified against the cloud snapshot, and
receipt-based duplicate prevention after reopening. Deleting the disposable copy
retained its six-print device snapshot and downloaded cloud tombstone. Cleanup
restored the original signed-in account and exact original inventory; pending
uploads/conflicts are zero and database integrity/foreign-key checks passed.

The follow-up offline Android pass (29 October 2026) also passed. With no active
network verified before confirmation, a deleted device copy restored with fresh
IDs and all four retained prints; five new-copy operations remained queued.
The copy survived stopping/reopening offline. After reconnecting with Spool in
the background, the OS retry job uploaded automatically without opening the app
or tapping Sync now. The actual cloud snapshot matched every copied field and
history UUID; pending changes became zero without duplicate rows or receipts.
Disposable copies were deleted through the app and verified tombstoned in the
cloud. Final inventory is exactly the original 24 spools and 31 prints, with no
pending changes/conflicts and restored network settings. No product defect was
observed in the covered cases.

Complete screenshot layout review was obscured by a floating call. Local-side
archive restoration, iOS runtime, real two-device behavior and full E2E were not
phone-tested.

An unobscured visual review can be completed separately when the phone is available.


## Device-only recovery removal (Step 11)

Saved copies remain until manually removed. Recovery offers "Remove from this
device" from the list and preview, with a confirmation identifying the brand,
source kind and saved date. Removal also works for copies with an unreadable
preview. The confirmation explicitly limits removal to this installation and
explains that cloud copies may be available elsewhere or after reinstalling.
No automatic expiry, cloud deletion or account deletion is introduced.

Room schema23 adds an owner/source exclusion table without changing existing
entities. One transaction records the exclusion and deletes the selected retained
deleted-version row or clears only its selected conflict snapshot column. The
other conflict version and archive metadata remain intact. List, preview and
restore exclude removed sources; a trigger suppresses recapture of that same
source during normal sync on this installation. Repeated cloud pages still
advance the cursor. Removal is idempotent, scoped to the current account/session,
and can run offline. Failures roll back both payload removal and exclusion.

Active inventory/history, restored copies, pending operations/frozen requests,
restore receipts, remote revisions and pull cursors are untouched by removal.
It never queues a cloud delete or wakes the uploader. Sync records can retain
inventory payloads needed by the existing protocol. This is removal from local
Recovery, not secure erasure or deletion of every copy of that inventory. Clearing
app data/reinstalling removes local exclusions; a downloaded cloud snapshot may
then be available again.

Verification:153 selected tests passed (data/native73, database/native15, shared
Android host65), including12 new cases covering migration22 preservation,
individual conflict-side removal, failed-write rollback, owner/session isolation,
corrupt copies, duplicate confirmation and saved-state recreation, retained
receipts, offline removal and suppression after restart/repeated cloud pages.
The recapture test also verifies that exclusion cannot block a subsequent real
spool/history deletion or its outbox. Android build/lint and shared iOS compilation
passed.

A focused Android phone pass (29 October 2026) also passed upgrade22-to-23
preservation, cancellation, list/preview removal of two retained test copies,
persistence after reopening and normal sync, and read-only cloud verification
that every saved spool field and all four retained prints stay unchanged there.
All other application tables, including receipts, outbox and cursors, remained
unchanged. Final inventory is the exact original24 spools/31 prints, pending0,
conflicts0, integrityok and foreign-key errors0.

The pass found clipped removal-confirmation text in landscape. The text area now
scrolls; portrait/landscape screenshots and UI trees confirm the whole explanation
is accessible and action buttons stay visible. Rotation/cancellation after the
fix preserve every data table. Android build/lint,65 shared host tests and shared
iOS compilation passed again after this UI-only fix.

Conflict-side/unreadable-copy removal, offline removal, failed writes and account
switches were covered by automated tests rather than this phone pass. No iOS
runtime, actual two-device or full E2E pass; no server mutation from removal.


## Profile display-name editing (Step 12)

Account / Edit name prefills the currently displayed name and offers Save name
or Cancel. Signup remains optional and unchanged; missing provider names are
allowed. Only name is editable: provider-managed email remains read-only, and
there is no photo, avatar, phone number or additional registration form.

Saving calls the authenticated Supabase Auth updateUser endpoint with only
user metadata data.spool_display_name. This application-owned key takes priority
over provider display_name/full_name/name, so later Google responses containing
an updated provider name do not replace the user's saved choice. No email,
password, roles or ownership fields are sent. Updates use the current user's
credentials, check the expected permanent account ID, and serialize with sign-in
and sign-out. Metadata is display data only and never authorizes inventory access.
No new database schema, migration, table, permission, secret or dependency.

Name saves require connectivity; this step does not add an offline profile-upload
queue. The last successfully saved name remains in the existing cached auth
session for offline display. Editing and failed-save drafts survive configuration
changes and supported saved-state recreation through an account-bound
SavedStateHandle. Drafts are cleared on account changes or Cancel; saving never
replays automatically after recreation. Blank, over80-character and control-filled
names are rejected; names are trimmed and Unicode is supported. A provider name
longer than80 characters can be shortened before saving. Busy actions ignore
repeated taps, failures/timeouts retain the draft, and errors never expose tokens
or provider exception details. The existing themed text field now supports an
enabled parameter so the draft is disabled during a save. The editor's content
scrolls for limited-height layouts.

Verification:218 selected tests passed plus1 existing opt-in live probe skipped
(network Android36 passed/1 skipped, network native35, data native73, shared
Android host74). Fifteen new distinct cases (6 SDK/MockEngine cases on Android
and iOS,9 ViewModel cases) cover name-only request payloads, SDK session caching,
subsequent provider-name changes, wrong account/invalid input, failure/retry,
serialization with sign-out, prefill/cancel, duplicate taps, saved-state drafts,
account switches/late replies, missing/long names and timeout feedback. The existing
real-Room ownership test also verifies name/email changes preserve inventory,
pending rows and the inventory session revision. Android build/lint passed
(zero errors,56 existing warnings), and shared iOS compilation passed.
A focused Android phone pass (29 October2026) passed prefill/cancel, blank-name
validation, an actual temporary name save verified in Supabase, cached-name
restoration after reopening, and preservation after real Google sign-out/sign-in.
Offline Save name with no active network shows an error and retains the draft;
network settings were restored. The original visible name was restored using the
app; its new custom metadata key retains that original name. Permanent account
ID, email and Google provider name stayed unchanged.

The pass found that the landscape keyboard collapsed the old dialog's input
area. The editor now uses a themed BasicAlertDialog/Surface with the heading,
field and actions in one scrollable column. Post-fix phone screenshots/UI trees
verify visible editable text, reachable Save/Cancel actions, retained rotation
draft and cancellation. Android build/lint,74 shared host tests and shared iOS
compilation passed again after the UI-only fix.

Every Spool application data table remained identical to its pre-test state:
original24 spools/31 prints, queues, receipts, recovery copies and sync cursors.
Pending0/conflicts0/integrityok/FKerrors0; no new Spool crash. No iOS runtime,
two-device propagation or full E2E pass was performed.

Reference: [Supabase Kotlin profile metadata update](https://supabase.com/docs/reference/kotlin/auth-updateuser).

References: [RLS](https://supabase.com/docs/guides/database/postgres/row-level-security),
[column permissions](https://supabase.com/docs/guides/database/postgres/column-level-security),
[migrations](https://supabase.com/docs/guides/local-development/database-migrations),
[migration API](https://supabase.com/docs/reference/api/v1-apply-a-migration),
[WorkManager constraints and retries](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work).

## Account deletion

`20261029020000_account_deletion.sql` adds `delete_spool_account(p_expected_owner uuid)`.
Only the authenticated caller can delete their own permanent account ID. The RPC
uses a fixed empty search path and the same per-owner advisory transaction lock
as inventory upload. It deletes `auth.users`; existing foreign keys cascade the
account's active inventory, history, tombstones, upload receipts and change records.
No privileged key is shipped in the app. Replaying the same confirmed request
with the same still-valid JWT is safe. A later Google sign-in can create a new,
empty Spool account with a new permanent ID; it does not restore the deleted one.

The account screen requires explicit confirmation. Deletion requires a connection
and includes unsynchronized changes on the initiating device. Guest inventory and
other accounts are preserved. DataStore journals the owner ID before the request
and records successful server confirmation before local cleanup. The Room purge
runs transactionally with outbox/recovery capture suppressed. It removes only the
confirmed owner's inventory, history, queues, cursors, conflict/recovery payloads
and restore/removal receipts. The account session is then cleared, and its old
inventory scope is invalidated. Google credential-state cleanup is best effort.
There is no Room schema change.

A request timeout or rejected response never authorizes local data deletion. That
account remains on Account with writes and sync paused and an explicit Retry action.
OS jobs are canceled. Unconfirmed cloud deletion is not automatically retried on
app startup. A persisted confirmed deletion finishes local cleanup on startup
without another server deletion, including after a local transaction failure.
If a response is lost and the old token later becomes unusable, support may be
needed to confirm the old account's deletion; signing in again must never delete
a newly created account or transfer the old inventory into it.

Account deletion does not remotely erase offline caches on other devices or system
backups, and is not a promise of forensic erasure of SQLite pages, infrastructure
logs or provider backups. These limitations are disclosed in the confirmation and
public policy. Those copies require device/backup controls and provider retention.

Public deletion-request resource:
https://sites.google.com/view/spool-privacy/account-deletion

The page allows a support request without reinstalling the app. Requests go to
`spool.help@gmail.com`. Verify ownership before deleting anything; an email address
alone must not authorize deletion of an unrelated account. Resolve the exact
permanent Spool user ID using the authenticated Supabase dashboard, verify it
against the request, and use Supabase's user deletion operation for that verified
user only. Confirm completion to the requester. Do not ask for passwords or tokens.
Any legally required retention, provider backups or verification issue should be
explained honestly. Never reuse a new account's ID to retry an old deletion.

Run `supabase/tests/account_deletion.sql` as postgres after migration. It tests
anonymous/missing-subject denial, wrong-owner and null-owner rejection, successful
self-deletion, replay and cascade isolation using disposable fixtures inside a
rolled-back transaction. No existing users are selected for deletion.

A focused Android phone pass on 2026-10-29 verified confirmation/Cancel, rotation,
offline retention, restart, explicit online retry and cloud/local cleanup using two
disposable accounts. The paused-deletion sync display was corrected and retested.
Original 24 spools and 31 prints and protected cloud fingerprints were unchanged;
the original account was restored. Screenshots and temporary test credentials were
removed. iOS runtime, two-device offline caches and full end-to-end release checks
remain separate. Do not delete existing user accounts as a smoke test.

## Stock corrections and history checkpoints

Deploy `20261226175128_stock_checkpoints.sql` before releasing Room schema 24 clients.
The new nullable `inventory_usage_logs.stock_covered` field travels through existing
upload, pull, conflict and recovery snapshots. It contains no credentials or new
personal information. RPC access controls, account checks and upload receipts are
unchanged. Existing frozen requests remain valid. A missing or stale false flag
cannot clear an already covered server record.

The server migration only adds a nullable column and replaces the upload RPC.
It does not rewrite existing history, including deleted rows. Existing weights,
costs, UUIDs, revisions, pull cursors, tombstones and upload receipts stay unchanged.
This avoids deletion-trigger failures and metadata-only sync events during deployment.

A scale reading, drying measurement or manual stock correction covers all existing
prints in the same local transaction. Editing/deleting those prints changes history
without adjusting the corrected stock. Prints recorded afterward continue to adjust
stock and the expected dry baseline. UUID membership, rather than wall-clock order,
handles equal timestamps, backdated records and clock changes.

Legacy data did not record which prints preceded the last reading. During the
on-device Room migration, existing prints on rolls with saved weighing/drying
evidence are conservatively covered. Cloud rows keep NULL until a client supplies
checkpoint metadata. New clients apply the same conservative rule on first download.
Prints on other legacy rolls retain their existing adjustment behavior.
Previously overwritten weights and unknown manual correction times cannot be
reconstructed. Earlier app versions still have their original local calculation
behavior; the server migration does not patch old clients.

Run `supabase/tests/stock_checkpoints.sql` alongside the existing SQL suites after
applying the migration. These tests use synthetic users inside a rolled-back
transaction and cover explicit false, SQLite flags, legacy requests, monotonic
coverage, pull metadata and invalid flag rejection.

For a populated upgrade and rollback rehearsal, the following uses only an in-memory
Postgres database. It cannot connect to a live project and adds no app dependency:

```sh
npm install --prefix /tmp/spool-checkpoint-rehearsal --no-audit --no-fund @electric-sql/pglite@0.6.4
node supabase/tests/run_stock_checkpoint_upgrade.mjs /tmp/spool-checkpoint-rehearsal/node_modules/@electric-sql/pglite/dist/index.js
```

The rehearsal seeds data through the previous upload RPC before applying the new
migration: live measured stock, individually deleted prints, a deleted roll with
deleted children, two accounts sharing a spool UUID, a frozen upload receipt and
an unsent older-client request. It compares all existing persisted fields and RPC
permissions, retries the old receipt, sends the pending request, runs the six SQL
suites and forces a failed migration to verify full rollback. Minimal Supabase auth
functions are stubbed locally. Production schema drift, deployment locks and actual
Play-installed app behavior still require controlled verification before release.

## Purchase and print currencies (next release)

Apply `20261227090617_currency_snapshots.sql` before installing currency-aware
clients against the cloud project. This migration was applied to the Spool project on 27 December 2026. It adds nullable `currency_code` columns without
backfilling existing inventory, changing amounts, receipts, revisions or cursors.
New purchases store the chosen purchase currency. New prints copy it; editing a
purchase or the default currency never relabels existing prints. Legacy currency
remains unknown. Selecting a currency is a correction, not exchange conversion.

Older clients can continue syncing legacy records and non-financial edits to new
records. Missing currency metadata preserves the saved currency. They must update
before changing price/capacity on a currency-aware purchase or grams/cost on a
currency-aware print. The server rejects those writes atomically rather than
silently repricing saved money. Print currency cannot be changed after it is known.
Delete operations retain known print amounts/currency in the tombstone. Existing
idempotent retries return their original receipts before new validation is applied.

Room migration 24 to 25 preserves existing queue IDs and frozen request bytes and
reinstalls outbox/recovery triggers with currency fields. Recovery copies and
conflict snapshots preserve currency independently for the purchase and each print.
Amounts and derived rates still use the existing `Double` representation; decimal
money arithmetic and explicit unknown/free price semantics are separate work.

Run the populated local upgrade rehearsal and existing SQL suites without a live
project using an installed PGlite module:

```sh
node supabase/tests/run_currency_snapshot_upgrade.mjs /path/to/pglite/dist/index.js
```

Deployment verification on 27 December 2026: existing cloud row fingerprints,
receipts, revisions/cursors and access policies were unchanged after migration.
All seven live rollback-only SQL suites passed. The connected Android phone passed
purchase/print currency, legacy unknown currency, offline persistence, automatic
background upload after reconnect, and cloud Recovery currency checks. Test rolls
were removed through normal deletion. No two-device or iOS UI pass is claimed.

## Roll archive

`20261228015651_archive_rolls.sql` adds nullable `inventory_spools.archived_at`
(epoch milliseconds). Apply it before installing archive-aware clients against a
cloud project. This migration was deployed to Spool on 28 December 2026. Existing
rows, amounts, history, receipts, revisions and cursors were unchanged. Room migration 25 to 26 similarly keeps existing rows active and
preserves queued operations and frozen request bytes while replacing serializers.
Archive and restore are spool updates, not cloud deletion or recovery purge.

New snapshots carry `archived_at`; explicit NULL restores the roll. Missing metadata
from older clients preserves the server archive state. An older app may still show
an archived roll, but the upload RPC rejects new prints while the server roll stays
archived. Existing history corrections and nonfinancial updates remain supported,
subject to currency protections. A new/restored aggregate can upload an archived
roll with its preserved history. Prints recorded while active but not yet uploaded
can be included in the same batch that first archives it. Revision checks still
protect concurrent writes and account ownership checks/grants are unchanged.

Archive state survives pull, conflict snapshots, deletion recovery and recovery
copies. An archived recovery copy appears in Archived rolls and can be restored to
active inventory from its details. This is explained in the Recovery preview and
confirmation. Archiving does not alter net stock or recorded print costs. Archived
rolls are excluded from Fit Check and new low-stock notification checks.

Run the populated archive upgrade, frozen request retry, recovery aggregate and
forced rollback rehearsal with all current SQL suites locally:

```sh
node supabase/tests/run_archive_upgrade.mjs /path/to/pglite/dist/index.js
```

Historical checkpoint/currency upgrade runners now test their own upgrade boundary
before applying later migrations for the full current SQL suite. This prevents new
regression suites from accidentally running against an obsolete fixture schema.
The live migration and all eight rollback-only SQL suites passed on 28 December
2026. Targeted physical Android testing covers archive/restore, retained history,
offline persistence, background upload after reconnect, controlled cloud restore
download and archived Recovery copy upload. No actual two-device or iOS UI pass is
claimed.

## Security advisor review

`20261228023220_restrict_internal_rls_helper.sql` was deployed on 28 December
2026. It revokes client and PUBLIC execution of the platform-managed
`public.rls_auto_enable()` event-trigger helper. The function owner, body,
`ensure_rls` trigger and automatic RLS behavior are preserved. Databases without
this optional platform helper are supported; an unexpected return type fails
the migration instead of changing an unrelated function's permissions.

The helper's anonymous and authenticated execution warnings cleared after
deployment. Existing inventory, history, tombstones, receipts, counters, cursors,
RLS policies and app RPC definitions/grants matched their pre-deployment
fingerprints. All nine rollback-only SQL suites passed on the live project,
including an actual table-creation probe that verified automatic RLS still works.
The probe and all synthetic users/data were rolled back.

Four authenticated SECURITY DEFINER advisories intentionally remain for upload,
pull, conflict snapshot retrieval and account deletion. These RPCs require the
caller's authenticated UUID to match the requested owner, pin an empty search
path, and deny anonymous execution. Removing their app grants or changing their
execution mode would break the protected sync/deletion protocol. Ownership,
anonymous rejection and cross-account isolation are covered by the SQL suites.
Recheck these safeguards whenever an RPC changes; the advisor is not a guarantee
of either a vulnerability or safety.

Leaked-password protection remains disabled on the current Free plan. Supabase
documents this feature as Pro and above. No subscription, password/provider
setting or sign-in behavior was changed during this review. See
[password protection](https://supabase.com/docs/guides/auth/password-security#password-strength-and-leaked-password-protection)
and [privileged function advisories](https://supabase.com/docs/guides/database/database-linter?lint=0029_authenticated_security_definer_function_executable).

Run the isolated permission migration and all current SQL suites with and without
the platform helper, including forced rollback and safe replay checks:

```sh
node supabase/tests/run_security_permissions.mjs /path/to/pglite/dist/index.js
```


## Permanent print cost basis and price state

`20261231084032_print_cost_basis.sql` was deployed to Spool on 31 December
2026, with its version and exact SQL recorded atomically in migration history.
The Room 27 build can now be tested against the cloud schema.

Nullable `price_known` distinguishes an explicit free purchase (`true` with zero)
from an unknown purchase (`false` with zero). NULL retains legacy ambiguity:
positive legacy amounts remain displayable and zero legacy amounts show Price
unknown. Editing an unrelated field preserves the legacy marker. Blank entry
means unknown; explicitly entering zero means free. Restocks record their own
price state independently. No currency is guessed from Settings for history.

New priced prints save `cost_basis_amount` and `cost_basis_grams` as decimal text,
plus their saved currency and price state. History corrections calculate directly
from this fixed ratio, including repeated corrections after the purchase changes.
New unknown-price prints retain zero as the compatible numeric placeholder and
show Price unknown. Explicit free prints retain a zero basis and show Free.
Legacy rows are not backfilled or repriced. On the first correction of a legacy
positive print, its existing effective amount/grams may be frozen; this does not
reconstruct a lost original purchase rate. A zero-gram legacy print retains its
saved amount. A new known-price print without a valid basis is rejected rather
than incorrectly displayed as free.

Room migration 26 to 27 adds nullable columns, preserving original values, pending
operation IDs, payloads and frozen upload bytes. Cloud migration adds columns and
replaces the upload RPC while retaining owner/revision checks, idempotent receipt
replay and existing grants. Snapshot validation bounds decimal parser inputs.
Missing metadata from older writers preserves the saved state. Financial edits
that omit required metadata are rejected with an update-required error, while
unchanged metadata edits and deletion retain the saved fields. Existing cost
bases cannot be replaced. Saved bases and price state travel through pull,
conflict choice, archive, deletion snapshots and Recovery copies.

Decimal arithmetic uses 34 significant digits and half-even division. Currency
rounding is for display only. Existing numeric amount/weight fields remain Double
at storage and wire boundaries; the immutable ratio is stored as decimal text.
This is not a wholesale replacement of all legacy numeric storage.

Run the populated cost-basis upgrade, unchanged frozen retry, legacy request,
forced rollback and all SQL regression suites in isolation:

```sh
node supabase/tests/run_cost_basis_upgrade.mjs /path/to/pglite/dist/index.js
```

Historical upgrade runners apply newer migrations only after validating their
own upgrade boundary. The permission rehearsal covers both presence and absence
of Supabase's optional RLS event-trigger helper. No authentication/provider or
RLS policy/grant changes are included in the cost-basis migration.

Live verification on 31 December 2026 passed all ten rollback-only SQL suites.
The deployed upload function and recorded SQL match the local migration. All
original inventory, history, tombstone, receipt, revision/cursor fingerprints,
existing function grants, table grants, RLS flags and policies were unchanged
after deployment and tests. New metadata remains NULL on original rows. The
private validator is not executable by anon/authenticated roles. Five pre-existing
security findings remain unchanged: four intentional authenticated definer RPC
advisories and leaked-password protection disabled on the Free plan. No new
security finding was introduced. Physical-device verification of Room 27 and the
new synced fields remains a separate test step.


## Weight verification

Migration `20261231135923_weight_verification.sql` was deployed on 31 December
2026 before installing the Room 28 test build. The exact migration SQL is recorded
in schema_migrations. The app uploads the new `weight_verification` field; the
matching RPC is now deployed. This backend deployment does not publish an app
release.

The nullable text column holds a bounded serialized record of physical-roll
identity and the latest measurement method, timestamp, previous/net/gross/tare
weights and reason. Old inventory remains NULL. Validation rejects malformed,
nonfinite, negative and inconsistent scale records. The private validator has no
client EXECUTE grant. No auth/provider or RLS policy changes are included.

Old writers omitting the new field preserve it on unrelated edits. If they change
stock, material or capacity, their write clears the measurement claim while
retaining physical-roll identity. This conservatively requests confirmation on
the new client. Receipt replay, ownership checks, revisions and deletion behaviour
remain in the existing upload protocol. Saved records travel through pull,
conflicts, archive and recovery copies. No migration guesses pooled entries,
reassigns historical usage or reprices inventory.

Rehearse the populated upgrade and all SQL regression suites without connecting
to production:

```sh
node supabase/tests/run_weight_verification_upgrade.mjs /path/to/pglite/dist/index.js
```

This rehearsal also verifies unchanged old values, queued legacy requests, frozen
receipt replay, RPC security metadata and full rollback after a forced failure.
Live preflight matched the expected previous migration and exact upload body.
Deployment checked original data and existing policies/table/RPC permissions in
the same transaction, rolling back on any mismatch, and recorded the exact SQL
atomically. All eleven live rollback-only SQL suites passed. Existing data and
security fingerprints matched preflight after those suites. Security advisor
identities remained unchanged at five existing findings. The new validator is
not executable by anon/authenticated roles. Device acceptance results are tracked
in the local audit notes; iOS UI and two-device acceptance remain separate.


Targeted Android Room 27 to 28 acceptance completed on 1 January 2027: legacy
identity remains unknown, approximate/custom tare and net records sync, offline
measurement confirmation survives restart and reconnect, and recovery copies
retain the record and historical cost basis. Existing phone inventory is checked
against its pre-test snapshot. Landscape keyboard dialog issues found in the
pass were corrected in shared Compose and retested on the same device. No app
release, git commit or push is included in this deployment/test step.
