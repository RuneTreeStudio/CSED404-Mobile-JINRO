# Cloud: the logs of every phone, and the cycles they give

The phones keep logging what they see, and send it here. A job estimates the cycles of the lights from
everyone's logs, and the phones can download the result.

```
 phone (CloudSync) ──POST /events──▶ Lambda (api.py) ──▶ table "events"
                                                             │
 table "crossings" ──────────────▶ Lambda (estimate.py) ◀────┘   every night
                                          │
 phone ◀──GET /cycles── Lambda (api.py) ◀─┴─ table "cycles"
```

It is fully serverless: no machine of ours runs anywhere. AWS starts the functions only when a request
arrives or the time of the job comes, and there is nothing to patch or restart.

Status: **the collection is deployed** (Seoul), and one real phone has sent events that reached the table.
**The estimation is deployed, and the app downloads the cycles.** It does not estimate any itself.

## What each part does

| Part | Role |
|---|---|
| **Lambda** (`src/lambdas/api.py`) | Runs our Python code on demand. Checks the key, validates every event, refuses duplicates, writes to the table. It is the only thing allowed to write to it. Also gives the phones the last estimation. |
| **Estimation** (`src/lambdas/estimate.py`) | Every day at 3:00 in Korea, and when a phone asks, reads all the events, estimates the cycles with `src/estimator/` and stores them. Stops at once when there is no new event. |
| **Function URL** | The public HTTPS address of the Lambda. It has no AWS authentication on purpose: the `x-api-key` header is the protection, checked by the function. |
| **DynamoDB** | The database, managed by AWS. It only stores: `events` (what the phones sent), `crossings` (where each crossing is) and `cycles` (the last estimation). |
| **CloudWatch alarms + SNS** | An e-mail when a function fails at least once in an hour. |
| **SAM** (`template.yaml`) | Describes all of the above in one file, and `sam deploy` creates it. Rebuilding the same stack on another account is one command. |

The app never talks to DynamoDB directly: that would require AWS credentials inside the APK, and anyone
can unpack an APK. The function in between also validates the data.

## What is sent

`POST /events` with header `x-api-key` and body `{deviceId, sentAt, events: [≤ 100]}`.

| field | tap | inferred (a crossing) |
|---|---|---|
| `eventId` | `"<deviceId>:tap:<datetime>"` | `"<deviceId>:inferred:<datetime>"` |
| `crossingId` | `osm:way/…`, `osm:node/…` or `local:<uuid>` | same |
| `direction` | `A_TO_B` / `B_TO_A` (optional) | same |
| `datetime` | ms | ms (start of walking) |
| other | `isRed`, `counter` (int 0..999, optional), `matchConfidence`, `accuracyM` | `endDatetime`, `waitMs` (0..3.6e6), `confidence` |

Raw events, not interpreted observations: how a tap and a crossing are interpreted
(`LightLog.interpret`, `Observation`) is still changing, and raw events let it change without
collecting again.

Answers: `200 {accepted, duplicates, rejected: [{eventId, reason}]}` · `422 clock_skew` (`sentAt`
is more than 30 s off) · `413` (> 100 events) · `401`. Sending an event twice is harmless.
`GET /health` (with the key) returns `{ok, serverTime}` to check a deployment.

### What the app uploads, and what it does not

- **Only points assigned to a crossing.** The crossing id is the only place information that is sent,
  so a point without one would be useless on the server, and could only be located with coordinates.
  It stays on the phone; if it is assigned later it is uploaded then (the "already uploaded" set is
  keyed by `eventId|crossingId|direction`, so a changed crossing is uploaded again).
- **Never** latitude, longitude or heading.
- **When:** about once a day in the background (WorkManager: needs a network and a battery that is not
  low, runs even if the app is closed, at a time the system picks), or when the user presses
  "Envoyer ses logs" in the settings. A failed attempt costs nothing: the next one sends everything
  still missing, 100 events per request. The app works offline exactly as before.
- **Event ids** come from the device id and the date, never from Room ids (the local database is
  recreated on schema changes).
- **Clock.** Each batch carries the time (`sentAt`) from the clock that dates the events: GPS, or the phone's
  own when GPS has none. If it differs from the server's by more
  than 30 s, the whole batch is refused (`422 clock_skew`) and stays pending on the phone: nothing wrong
  is stored, nothing is lost. The settings tab shows the refusal and the measured skew. The server
  answers with that skew, which the clock-synchronisation work could use. The daily job does not retry
  a clock error within the day: it would fail again.

## What is estimated

`GET /cycles` with header `x-api-key` returns
`{version, computedAt, cycles: [{lightId, patterns: [...]}]}`. A pattern has the fields of `CyclePattern` in the
app's `CycleModel.kt`, under the same names, and never the logs it rests on. `computedAt` is null until the first estimation. All the lights
come at once, so the server does not learn which ones a phone is interested in. The countdown itself stays on
the phone (`Forecast.kt`): it changes every second and has to work offline.

- **`src/estimator/` is the only estimation.** [docs/cycle-estimation.md](../docs/cycle-estimation.md) explains it. It
  was first written in Kotlin, in the app: `tests/pattern_cases.txt` keeps what that version found, to notice any
  change. After a deliberate one, update that file and raise `ESTIMATOR_VERSION`, so that the job does not skip.
- **Everyone's logs are put together, but each phone is interpreted on its own** (`interpretation.py`). Red then
  green tapped by one person shows the light changing. Tapped by two people, it does not: the second may have
  come in the middle of the green, and the start would be estimated late.
- **An event moved to another crossing** in the app is stored twice. Only the last one counts.
- **A crossing missing from the `crossings` table** is estimated on its own, without its neighbours and with the
  usual length. That is the case of every `local:` crossing created in the app.
- **Where the map shows no signal**, walks are ignored unless someone tapped a colour there, as in the app.

### Is there anything newer, and running the job by hand

- `GET /cycles/latest` returns `{computedAt, lights, run}`. A phone whose own `computedAt` is the same has the
  latest cycles. `run` is the last run of the job: `{startedAt, finishedAt, changed, lights}`, or `failed` in place
  of the last two. Without `finishedAt` it is in progress, or was cut off if it started over 5.5 minutes ago.
- `POST /estimate` starts the job and answers at once: `202 {started, since}`. It is over when `run.finishedAt` is
  `since` or later; ask `GET /cycles/latest` every few seconds. `started: false` means a run was already in
  progress, which may miss what was sent a moment ago. `429 {retryAfterMs}`: too soon after the last run. The wait
  is one minute, or ten times as long as that run took.
- Without new events, the job stops at once and `computedAt` does not change.

### The crossings table

It is filled from the app's own file, `pohang_crossings.tsv` (OpenStreetMap, Pohang only), with
`tools/load_crossings.py`. Run it again when that file changes, or with the file of another area. That file
also holds crossings OpenStreetMap lacks, traced from satellite imagery: they have `local:` ids, but unlike
those created in the app, every phone has them and the table knows where they are.

### Crossings that are not in OpenStreetMap

A crossing created in the app gets a `local:<uuid>` id and is uploaded like any other. Limit: it exists
only on that phone. Two people creating the same light get two ids, and the server only receives the
id, not where it is. Collecting is not affected, but each is estimated on its own.
Simplest fix while the project is small: add the crossing to OpenStreetMap, which gives it an `osm:` id
for everybody.

## In the app

The upload code is in `data/cloud/` (`CloudApi`, `CloudEvents`, `CloudStore`, `CloudSync`,
`CloudSyncWorker`, `PendingEvent`) and the screen is `SettingsScreen` with `SettingsViewModel`. The
**Réglages** tab of the navigation bar shows:

- whether the cloud is configured in this build (without `CLOUD_URL` and `CLOUD_API_KEY` the app works
  offline as before and the tab says so);
- four actions, one at a time, each ending with a popup that says how many and how long:
  - **Synchroniser les cycles** downloads them. Disabled when the phone already has the last estimation;
  - **Envoyer ses logs** runs the same upload as the daily job. It shows how many events wait, and how the last
    attempt ended (sent, refused for the clock, or network failure);
  - **Déclencher l'algorithme** runs the estimation now (`POST /estimate`) and waits for its end (`EstimationJob`).
    It only counts what was already sent, and the new cycles still have to be downloaded;
  - **Vérifier la dernière version** asks `GET /cycles/latest`. Opening the tab does it too, without a popup;
- the device id (the handle for asking that this phone's data be erased, see Data protection);
- **the rows not uploaded yet**, newest first, each with a delete button and a confirmation. Deleting
  removes the row from the phone, so the cloud never receives it. A tap not assigned to a crossing is
  listed too, marked as never sent: it can be assigned in the list tab or deleted here.

The worker and the button share one lock (`CloudSync`), so two uploads never run together. Rows
already uploaded are not listed and cannot be deleted from the cloud from the app.

### The cycles it downloads

`CycleDownload` keeps the last answer of `GET /cycles` in a private file, so the countdown works offline. An
answer it cannot read never replaces a good one. It downloads again if the last time was before 4:00 in Korea,
after the daily upload and whenever the app comes to the screen: Android does not promise any exact hour.

The map shows these cycles and no others. A light the user just logged only appears there once its logs were sent,
used by the job and downloaded back.

## Why DynamoDB

The logs are events that are appended and never modified, and the estimation works crossing by
crossing. The table is keyed accordingly:

| | |
|---|---|
| partition key | `crossingId` |
| sort key | `eventId` |
| TTL | `expiresAt` (event date + 60 days) |

All the events of one crossing are one fast query, and the conditional write
(`attribute_not_exists(eventId)`) makes uploads idempotent. Limits, honestly:

- Inside a crossing the order follows the device id, not time: the reader sorts.
- Free-form queries (all events of a week, all crossings) need a `scan` or an index. `delete_device.py`
  scans, which is fine while the table is small (events expire after 60 days).
- DynamoDB has no spatial queries. The job reads the position of each crossing with events and compares
  them itself.

A SQL database (RDS, Aurora) would be more convenient for this, but it has no always-free tier for
continuous use, so it would start costing when the Free plan ends.

## Data protection

- A random `deviceId` links the events of one phone, so over time they can show where a person
  crosses and when. Treat them as personal data (pseudonymous), not anonymous.
- Events expire after 60 days (DynamoDB TTL on `expiresAt`).
- To erase a person's data, ask for the `deviceId` shown in the app and run
  `python tools/delete_device.py <deviceId> --table <EventsTableName>` (add `--yes` to delete).
- Say in the app what is collected and why before you give it to people outside the team.

## Layout

```
src/lambdas/    api.py (the phones), estimate.py (the nightly job), store.py (DynamoDB)
src/estimator/  the estimation, without anything of AWS
tools/          load_crossings.py, delete_device.py
tests/          pytest; DynamoDB is simulated with moto
template.yaml   the whole AWS stack (SAM)
```

```
pip install -r requirements-dev.txt
python -m pytest -q          # 53 tests
```

## Deploying

Everything below was done on Windows (PowerShell) and worked as written.

1. **AWS account.** Choose the **Free plan** at sign-up: no charge is possible. It lasts at most 6
   months, then the account closes. You can upgrade to the Paid plan (card) during the 90 days
   that follow to keep your data. Do it before, if you want to keep going. **Only the root user can
   upgrade**: find out who holds it now, not in month 6.
2. **Budget alert** (needs billing access, which an IAM user often lacks; optional on the Free plan):
   Billing → Budgets → a monthly budget of a few dollars with an e-mail alert.
3. **Do not work as the root user, and avoid long-lived access keys.** Sign in as an IAM user with the
   policies `AdministratorAccess` and `SignInLocalDevelopmentAccess` (SAM creates roles, so a narrower
   policy is fiddly). Then `aws login` (AWS CLI 2.32 or later) signs in through the browser and gives
   short-lived credentials. Check with `aws sts get-caller-identity`: it must name that user, not root.
   When a command says the session expired, run `aws login` again. (If your account uses IAM Identity
   Center instead, use `aws configure sso`, and `--profile <name>` on every command.) When asked
   whether to set up AWS skills and the MCP server for AI agents, answer `n`.
4. **Install the SAM CLI** (the Windows `.msi` from the AWS documentation), then open a **new**
   terminal and check `sam --version`. `sam build` needs the Python version of `template.yaml`
   (`python3.14`, supported by Lambda since Nov 2025) on the PATH, or Docker with `--use-container`;
   change `Runtime` to the version you have if needed.
5. **Generate the key**, keep it out of chat and git (a text file outside the repo is enough):
   ```
   python -c "import secrets; print(secrets.token_urlsafe(32))"
   ```
6. **Build and deploy** from this folder:
   ```
   sam build                # installs numpy for Lambda; boto3 is already there
   sam deploy --guided
   ```
   Answers: stack name `jinro-cloud`; region `ap-northeast-2` (Seoul); `ApiKey` = your key;
   `AlertEmail` = your address; confirm changes `y`; allow IAM role creation `y`; disable rollback `n`;
   "Function Url has no authentication, is this okay?" `y` (the key protects it); save the arguments `y`.
   Read the change list (all `Add` the first time), answer `y` to `Deploy this changeset?`, and
   copy the `ApiUrl` and `EventsTableName` outputs. `samconfig.toml` is git-ignored: keep it that way.
   Click the link in the e-mail "AWS Notification - Subscription Confirmation", or the alarm
   stays silent. Do **not** set reserved concurrency on the function: new accounts have a low limit
   and it can block the deploy.
7. **Check the server.**
   ```
   curl.exe -H "x-api-key: <key>" "<ApiUrl>/health"     # → {"ok": true, "serverTime": …}
   curl.exe "<ApiUrl>/health"                           # → unauthorized (no key, refused)
   ```
   (`curl.exe`: in PowerShell, `curl` is another command.)
8. **Connect the app** (`data-logger`; open that folder, not the repo root, in Android Studio).
   Without the two values below the app works offline as before.
   - `data-logger/local.properties` (already git-ignored, never commit it), no quotes, no spaces around `=`:
     ```
     CLOUD_URL=<ApiUrl>
     CLOUD_API_KEY=<your key>
     ```
   - `app/build.gradle.kts`: `import java.util.Properties` on the first line; above `android { }`
     `val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }`;
     in `defaultConfig`, one `buildConfigField("String", "CLOUD_URL", ...)` and one for `CLOUD_API_KEY`
     reading `localProps`; `buildConfig = true` in `buildFeatures`.
   - The WorkManager dependency (`androidx.work:work-runtime`; its Kotlin and coroutine extensions are
     in that artifact) in `gradle/libs.versions.toml` and `app/build.gradle.kts`.
   - `MainContainerScreen`: a `SETTINGS` entry in `AppTab` and `AppTab.SETTINGS -> SettingsScreen()`.
   - `MainActivity.onCreate`: `CloudSyncWorker.schedule(applicationContext)` (safe at every launch).
   - Nothing in `TrafficLightViewModel`: every upload goes through the daily worker or the button.
   The key ends up in the APK: it keeps strangers from filling the table, it is not a secret against
   someone who unpacks the app.

To redeploy after a change, run `sam build` then `sam deploy` (the saved answers are reused). To rotate
the key, deploy again with a new `ApiKey` and update `local.properties`.

## Testing with a phone

1. Phone clock on automatic (Settings → Date and time); time.is in the browser shows the offset.
2. Make a tap on a crossing the app has matched (or created). It appears in the list of the
   **Réglages** tab. Press **Envoyer ses logs** with a network: the row disappears and the last
   attempt shows the number of events sent.
3. On the computer, with a valid `aws login`:
   ```
   aws dynamodb scan --table-name <EventsTableName> --region ap-northeast-2 --select COUNT
   ```
   The count must grow by the number of assigned events. In the console (DynamoDB → Explore table
   items) an item holds the crossing id, the time, `isRed`… and no coordinates.

If the count stays at 0: no network, an unassigned point (the list marks it as never sent), a wrong
key in `local.properties` (`401`), or a clock more than 30 s off (`422`). The last attempt in the
settings tab tells which of the failures it was, except for a wrong key, which shows up as a failure
without more detail.

## What it costs

At this size, nothing: a few thousand requests a month against 1 million free, and 15 + 15
provisioned DynamoDB units (three tables) against the 25 + 25 that are always free. DynamoDB is provisioned
(not on-demand), so a flood of requests is slowed down instead of billed. After the Free plan
ends, keeping the account needs the Paid plan and a card: the same free allowances apply, but nothing
stops the billing by itself, hence the budget alert.

## Limits

- The key is in the APK. It stops casual abuse, not a motivated attacker: anyone who unpacks the app
  could add fake events. Per-device keys would be the next step.
- **The estimation takes longer the more days a light was logged**: on a laptop, 2 s for one light with 60 logs
  over 10 days, and 1 minute with 360 logs over 60 days, the longest events are kept. The job is
  stopped after 5 minutes. The nightly runs stay free whatever happens. Runs asked by phones come on top:
  at the very worst, with abuse all month long, about 5 dollars. About five lights logged every day would be too
  many. An e-mail would say so. A Lambda can be given up to 15 minutes (`Timeout` in `template.yaml`).
- `GET /cycles` says to the millisecond when a light was last logged, though not by whom. With few users, that
  can be enough to guess.
- Lights are taken to run a fixed plan. Those that adapt to traffic are not recognised.
- The scheduled daily run (Android decides the time, roughly every 24 h) has not been observed over
  several days; the button is the way to check the upload itself.
- Upload, estimation and download are verified end to end with the logs of two phones, not at scale. No countdown has been compared with a real light yet.

## What comes next

1. Compare the countdowns with a real light.
2. Telling fixed-time lights from adaptive ones (a classifier, SVR for the irregular ones).
