# Cloud: collecting the logs of every phone

The phones keep logging what they see. This folder adds a shared place where they send it, so that
the cycles of the lights can later be estimated from everyone's logs. **Nothing is estimated here.**
The estimation lives in the `cycle/` package of the prediction work; when it is ready, a job reading
this table will feed its `CycleSource` interface.

```
 phone (CloudSync) ──POST /events──▶ Lambda (api.py) ──▶ DynamoDB table "events"
```

One function, one table, one alarm. Nothing runs when nobody walks, and nothing is left to patch.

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

Answers: `200 {accepted, duplicates, rejected: [{eventId, reason}]}` · `422 clock_skew` (the phone
clock is more than 30 s off) · `413` (> 100 events) · `401`. Sending an event twice is harmless.
`GET /health` returns `{ok, serverTime}` to check a deployment.

Never sent: latitude, longitude, heading. The crossing id says where.

## Data protection

- A random `deviceId` links the events of one phone, so over time they can show where a person
  crosses and when. Treat them as personal data (pseudonymous), not anonymous.
- Events expire after 60 days (DynamoDB TTL on `expiresAt`).
- To erase a person's data, ask for the `deviceId` shown in the app and run
  `python tools/delete_device.py <deviceId> --table <EventsTableName>` (add `--yes` to delete).
- Say in the app what is collected and why before you give it to people outside the team.

## Layout

```
src/lambdas/   api.py (the function), store.py (DynamoDB, and a dictionary for tests)
tools/         delete_device.py
tests/         pytest; DynamoDB is simulated with moto
template.yaml  the whole AWS stack (SAM)
android/       ANDROID_INTEGRATION.md (the Kotlin files are in the app: data/cloud/)
```

```
pip install -r requirements-dev.txt
python -m pytest -q          # 19 tests
```

## Deploying

1. **AWS account.** Choose the **Free plan** at sign-up: no charge is possible. It lasts at most 6
   months, then the account closes. You can upgrade to the Paid plan (card) during the 90 days
   that follow to keep your data. Do it before, if you want to keep going. Check the details on the
   AWS Free Tier page when you sign up.
2. **Budget alert first.** Billing → Budgets → create a monthly budget of a few dollars with an
   e-mail alert.
3. **Do not work as the root user, and avoid long-lived access keys.** In IAM, create a user for
   deploying (console access, MFA on, policies `AdministratorAccess` and `SignInLocalDevelopmentAccess`;
   SAM creates roles, so a narrower policy is fiddly). Then `aws login` (AWS CLI 2.32 or later) signs in
   through the browser and gives short-lived credentials. Check with `aws sts get-caller-identity`:
   it must name that user, not root.
4. Install the AWS CLI and the SAM CLI. `sam build` needs the Python version of `template.yaml`
   (`python3.14`) on the PATH, or Docker with `--use-container`; change `Runtime` to the version you have if needed.
5. Generate the key (`python -c "import secrets; print(secrets.token_urlsafe(32))"`), keep it out of
   chat and git, then from this folder:
   ```
   sam build
   sam deploy --guided      # region ap-northeast-2 (Seoul); give ApiKey (≥ 24 random characters) and AlertEmail
   ```
   Confirm the e-mail AWS sends for the alarm. Do **not** set reserved concurrency on the function:
   new accounts have a low limit and it can block the deploy.
6. Put the `ApiUrl` output and the same key in `data-logger/local.properties`
   (see `android/ANDROID_INTEGRATION.md`). Never commit either.
7. Check it works:
   ```
   curl.exe -H "x-api-key: <key>" "<ApiUrl>/health"     # → {"ok": true, "serverTime": …}   (curl.exe: in PowerShell, curl is another command)
   ```

## What it costs

At this size, nothing: a few thousand requests a month against 1 million free, and 5 + 5
provisioned DynamoDB units against the 25 + 25 that are always free. DynamoDB is provisioned
(not on-demand), so a flood of requests is slowed down instead of billed. After the Free plan
ends, keeping the account needs the Paid plan and a card: the same free allowances apply, but nothing
stops the billing by itself, hence the budget alert.

## Limits

- **Not deployed by whoever wrote this.** The template was only checked as YAML and the Kotlin was never
  compiled. The API and the DynamoDB logic are tested (against moto).
- The key is in the APK. It stops casual abuse, not a motivated attacker: anyone who unpacks the app
  could add fake events. Per-device keys would be the next step.
- Events are only collected. Reading them back (for the estimation) will need a job with its own
  permissions on the table; the function here can only write.
