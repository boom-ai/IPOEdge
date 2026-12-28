# Setup

**You don't need this guide to use the app.** Since version 2.0 the "IPO data" GitHub workflow collects the data and the app reads it
straight from this repo. Install the APK from the Releases page and open it.

The rest of this page only matters if you want to run the optional Cloudflare Worker yourself. The app no longer uses it or `API_BASE`.

---

# IPOEdge setup guide (for beginners)

This guide takes you from nothing to a working IPOEdge app on your Android phone. You will:

1. Create a free Cloudflare account.
2. Create a storage area (KV namespace) for the Worker.
3. Create an API token so GitHub can deploy for you.
4. Add secrets and a variable to your GitHub repository.
5. Deploy the Worker and get its web address.
6. Build the Android app and install it on your phone.

Time needed: about 30 to 45 minutes. You need a GitHub account with access to the `boom-ai/IPOEdge` repository.

---

## Step 1: Create a Cloudflare account

1. Go to https://dash.cloudflare.com/sign-up and sign up with your email. The free plan is enough.
2. Confirm your email address.
3. Log in to the dashboard.

## Step 2: Find your Account ID

1. In the Cloudflare dashboard, open **Workers & Pages**.
2. Look at the right-hand sidebar. Copy **Account ID**. Keep it somewhere safe. You will add it to GitHub in Step 4.

## Step 3: Create the KV namespace

The Worker caches market data in a Cloudflare KV namespace called `IPO_KV`.

1. Open a terminal in the repository folder.
2. Go to the Worker folder and log in to Cloudflare once:

   ```bash
   cd worker
   npm install
   npx wrangler login
   ```

   A browser window opens. Click **Allow**.

3. Create the namespace:

   ```bash
   npx wrangler kv namespace create IPO_KV
   ```

4. The command prints an `id` value, for example `id = "0123456789abcdef0123456789abcdef"`. Copy that id.
5. Open `worker/wrangler.toml` in a text editor. Find the `[[kv_namespaces]]` section and paste the id into it, so it looks like this:

   ```toml
   [[kv_namespaces]]
   binding = "IPO_KV"
   id = "PASTE_YOUR_ID_HERE"
   ```

6. Save the file and commit the change to the repository.

## Step 4: Create a Cloudflare API token

GitHub uses this token to deploy the Worker on your behalf.

1. In the Cloudflare dashboard, click your profile icon (top right), then **My Profile**.
2. Choose **API Tokens**, then **Create Token**.
3. Pick the template **Edit Cloudflare Workers** and click **Use template**.
4. Keep the default permissions. Click **Continue to summary**, then **Create Token**.
5. Copy the token now. Cloudflare shows it only once.

## Step 5: Choose an admin token

The Worker has an admin endpoint protected by a password you choose. Make a long random string. On macOS or Linux you can run:

```bash
openssl rand -hex 32
```

On Windows, use any password manager to generate a 40 or more character random password. Copy the value.

## Step 6: Add the GitHub secrets

1. Open the repository on GitHub: `https://github.com/boom-ai/IPOEdge`.
2. Go to **Settings**, then **Secrets and variables**, then **Actions**.
3. On the **Secrets** tab, click **New repository secret** and add each of these:

   | Name | Value |
   |------|-------|
   | `CLOUDFLARE_API_TOKEN` | the token from Step 4 |
   | `CLOUDFLARE_ACCOUNT_ID` | the Account ID from Step 2 |
   | `ADMIN_TOKEN` | the random string from Step 5 |

   Secrets are write-only. GitHub will never show them again.

## Step 7: Deploy the Worker

1. In the repository, open the **Actions** tab.
2. Choose **Worker** in the left list, then **Run workflow**, then **Run workflow** again.
3. Wait for the green check mark. The run log shows the typecheck, the tests and the deploy.
4. Open the run's **Summary** page. It shows the Worker's web address, which looks like:

   ```
   https://ipoedge-worker.YOUR-SUBDOMAIN.workers.dev
   ```

   You can also find it in the Cloudflare dashboard under **Workers & Pages**.

5. Test it. Open `https://YOUR-WORKER-ADDRESS/v1/health` in a browser. You should see JSON with `"ok": true`.

If the Worker step is skipped with a warning, the Cloudflare secrets from Step 6 are missing or misspelled.

## Step 8: Point the Android app at your Worker

1. Still under **Settings**, then **Secrets and variables**, then **Actions**, open the **Variables** tab.
2. Click **New repository variable**.
3. Name: `API_BASE`. Value: your Worker address from Step 7, with no trailing slash, for example `https://ipoedge-worker.YOUR-SUBDOMAIN.workers.dev`.

## Step 9: Build the Android app

1. Go to **Actions**, choose **Android**, then **Run workflow**. Pick the `main` branch.
2. Wait for the green check mark. This takes about 5 to 10 minutes the first time.
3. If the run fails, open it and download the **test-reports** artifact at the bottom of the page. Share it when asking for help.

The workflow builds the APK and publishes it to a GitHub Release named `latest`.

## Step 10: Download and install the APK on your phone

1. On your Android phone, open this link in Chrome:

   **https://github.com/boom-ai/IPOEdge/releases/tag/latest**

2. Tap **IPOEdge.apk** to download it.
3. Open the file from the notification or your Downloads folder.
4. If Android says installs are blocked, tap **Settings** on that screen and allow installs from Chrome (or from your file manager). Go back and tap **Install** again.
5. Tap **Open** when installation finishes.

Android 8.0 or newer is required.

## Optional: Verify registrar endpoints with the probe

The probe checks whether the registrar websites still answer the way the app expects. It runs every day at 04:30 UTC and can also be started by hand.

1. Go to **Settings**, then **Secrets and variables**, then **Actions**, then **Secrets**.
2. Add a new secret named `PROBE_PAN`. Use a PAN that belongs to you, preferably one used only for testing.
3. Go to **Actions**, choose **Registrar probe**, then **Run workflow**.
4. Open the run's **Summary** page to read the results.

Be aware: a PAN stored as a GitHub secret sits outside your phone, which is different from how the app itself handles PANs. Only add this secret if you are comfortable with that. The probe is optional, and the app works without it.

---

## Troubleshooting

| Problem | What to do |
|---------|-----------|
| Worker step says "Deploy skipped" | Check the secret names in Step 6. They are case-sensitive. |
| `npx wrangler kv namespace create` asks you to log in | Run `npx wrangler login` from the `worker` folder first. |
| The app shows no IPOs | Check `https://YOUR-WORKER-ADDRESS/v1/health`. Then confirm `API_BASE` in Step 8 is exact, and rerun the Android workflow. |
| Phone says the app is not installed or the file cannot be opened | Download again from the Release page, and make sure the download finished. |
| Android build fails on tests | Download **test-reports** from the failed run and open the HTML report. |
