# Play Store release setup

How ForgeLog's automatic Google Play releases were set up, so the setup can be redone from nothing. Account details are left out: replace anything in `<ANGLE_BRACKETS>` with your own value.

## How it works

`.github/workflows/play-store.yml` signs in to Google and `.github/scripts/play_store.py` sends the phone and watch builds to Google Play. No Google password or key is stored: on each run GitHub proves which repository and workflow is running, and Google gives it short-lived access to a robot user (service account).

This guide assumes that the app already exists in Play Console, with its store listing and its phone and Wear OS tracks set up. For internal testing, tick your tester list under Test and release > Internal testing > Testers. Phone and Wear OS each have their own page; switch between them at the top.

## Setup

### 1. Create a Google Cloud project

Create a [new project](https://console.cloud.google.com/projectcreate) with the Google account you want to own it. Note its project ID and project number.

Then check [Billing > Your projects](https://console.cloud.google.com/billing/projects). Google may attach an existing payment card to a new project by itself. Nothing here needs billing, so use the three dots beside the project > Disable billing. Check the project name first, so you don't disable another one.

### 2. Enable three APIs

With the new project selected, enable:

- [Google Play Android Developer API](https://console.cloud.google.com/apis/library/androidpublisher.googleapis.com): sends releases
- [IAM Service Account Credentials API](https://console.cloud.google.com/apis/library/iamcredentials.googleapis.com) and [Security Token Service API](https://console.cloud.google.com/apis/library/sts.googleapis.com): let GitHub sign in

### 3. Create the robot user

Go to [IAM > Service Accounts > Create](https://console.cloud.google.com/iam-admin/serviceaccounts/create). Name it `Play Store releases`, with ID `play-releases`. Skip the optional steps: it needs no Google Cloud roles. Do not create a key.

Its address is `play-releases@<PROJECT_ID>.iam.gserviceaccount.com`.

### 4. Trust GitHub

Go to [IAM > Workload Identity Federation > Create pool](https://console.cloud.google.com/iam-admin/workload-identity-pools/create).

1. Name the pool `GitHub`, with ID `github`.
2. Add an OpenID Connect provider named `ForgeLog repo`, with ID `forgelog-repo`, issuer `https://token.actions.githubusercontent.com` and the default audience.

   ![Provider form](images/play-store-setup/provider.png)

3. Add these mappings:

   | Google | OIDC |
   |---|---|
   | `google.subject` | `assertion.sub` |
   | `attribute.repository_id` | `assertion.repository_id` |

4. Add this condition. It allows only this repository, only this workflow file, and only on `main`:

   ```
   assertion.repository_id == '1291868083' && assertion.workflow_ref == 'forgelog/forgelog/.github/workflows/play-store.yml@refs/heads/main'
   ```

   ![Mappings and condition](images/play-store-setup/provider-condition.png)

For a different repository, replace `1291868083` here and in step 5 with its ID, which `gh api repos/<OWNER>/<REPO> --jq .id` prints. Also replace `forgelog/forgelog` in the condition with `<OWNER>/<REPO>`.

### 5. Let GitHub act as the robot user

On the pool page, choose Grant access > Grant access using service account impersonation. Select `Play Store releases`, attribute `repository_id`, value `1291868083`. Dismiss the offer to download a config file.

![Grant access form](images/play-store-setup/grant-access.png)

### 6. Invite the robot user in Play Console

In Play Console, go to Users and permissions > Invite new users. Enter the robot user's address, add only this app, and tick:

- Release to production, exclude devices, and use Play App Signing
- Release apps to testing tracks

Google adds "Manage policy declarations" and "Manage deep links" to the first one, and they cannot be unticked. Give it no account-wide permissions.

![Play Console permissions](images/play-store-setup/play-permissions.png)

### 7. Add two GitHub variables

In the repository, go to Settings > Secrets and variables > Actions > Variables:

| Variable | Value |
|---|---|
| `PLAY_WORKLOAD_IDENTITY_PROVIDER` | `projects/<PROJECT_NUMBER>/locations/global/workloadIdentityPools/github/providers/forgelog-repo` |
| `PLAY_SERVICE_ACCOUNT` | `play-releases@<PROJECT_ID>.iam.gserviceaccount.com` |

### 8. Check it

Run the Play Store workflow on `main` with `dry_run` ticked, `internal-testing`, and a version that is already published on GitHub. It prepares the release with Google (uploading the builds if Google doesn't have them yet) and checks it, then discards it. Nothing is sent for review or released.

## Signing key

The builds are signed with an upload key, kept in these GitHub Actions secrets:

- `FORGELOG_RELEASE_KEYSTORE_BASE64`: the keystore file, encoded as base64
- `FORGELOG_RELEASE_STORE_PASSWORD`
- `FORGELOG_RELEASE_KEY_ALIAS`
- `FORGELOG_RELEASE_KEY_PASSWORD`

To set them up in a new repository, use the existing upload keystore. Only if there is none, create one outside the repository (`keytool` asks for a password, which is then both the store and the key password):

```sh
keytool -genkeypair -keystore upload-keystore.jks -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Then save the four secrets. The last three commands ask for the value, so it stays out of the shell history:

```sh
base64 < upload-keystore.jks | gh secret set FORGELOG_RELEASE_KEYSTORE_BASE64 --repo <OWNER>/<REPO>
gh secret set FORGELOG_RELEASE_STORE_PASSWORD --repo <OWNER>/<REPO>
gh secret set FORGELOG_RELEASE_KEY_ALIAS --repo <OWNER>/<REPO>
gh secret set FORGELOG_RELEASE_KEY_PASSWORD --repo <OWNER>/<REPO>
```

GitHub never shows a secret again after it is saved, so keep the keystore and its passwords in a password manager too.

If the upload key is lost, the app is not: Google holds the key that signs what users install. The Play Console account owner can request an upload key reset on the app's Play App Signing page. Create a new keystore as above for it. After Google accepts the new key, update all four secrets.

## Releasing

1. In a PR, set the same new `versionName` in both apps' `build.gradle.kts`, and give each app its own `versionCode`: target SDK, then `1` for phone or `2` for watch, then two digits each for major, minor and patch (1.2.3 is `010203`). With target SDK 36, version 0.3.1 is `361000301` on the phone and `362000301` on the watch. Also add `release-notes/<version>.txt` (500 characters at most, shown to users).
2. Merge it. GitHub publishes the release and sends phone and watch to internal testing.
3. Install it from Google Play on a phone and watch, and try it. Internal testing usually needs no review and no Publish. The first time, each tester opens the link under Internal testing > Testers > Copy link and accepts.
4. For production, go to Actions > Play Store > Run workflow, and choose `production` and the version. It releases the exact build that was tested.
5. When Google approves it, press Publish in Play Console > Publishing overview. Managed publishing is on, so nothing goes out before that. Publish releases everything that is approved and waiting, so check the list first.

`closed-testing` is there for outside testers. It works like `production`: Google reviews it, then you press Publish.

## If something goes wrong

| Problem | What to do |
|---|---|
| Release notes file is missing | Add `release-notes/<version>.txt` in a PR and merge it. The Release workflow then starts again by itself. If you had started Play Store by hand, run it again after the merge. |
| Google is already reviewing changes | Wait and run Play Store again, or tick `restart_review` to cancel that review and start over. |
| Version is not in testing | Run the workflow with `internal-testing` first. |
| Sign-in to Google fails | Check that the workflow ran on `main` and that `play-store.yml` was not renamed or moved. If the file or repository was renamed or moved, update the condition in step 4. If the repository ID changed, update step 5 too. |
| Expected one closed testing track | The error lists the tracks Google has. The script expects exactly one closed testing track for the watch. Google's name for it is `wear:Alpha`, with a capital A, while the phone's is `alpha`. |

**To cut off access at once:** in Play Console, go to Users and permissions > the robot user > Remove access.
