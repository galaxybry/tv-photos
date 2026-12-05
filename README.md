# TV Photos

A personal Fire TV app that shows photos and videos you pick from Google Photos, in a
grid or as a slideshow. Videos play with sound.

How it works:

- **Sign-in:** the TV shows a QR code. You scan it with your iPhone and sign in to Google there.
- **Picking:** the TV shows a second QR code. It opens the Google Photos picker on your iPhone, and you choose photos and videos.
- **Streaming:** the TV streams what you chose straight from Google. Nothing is copied to the TV.

Google only lets third-party apps see items you pick yourself. Since March 31, 2025, an app
cannot read your whole library.

Works on: Fire TV Stick 4K (1st gen), Fire OS 6 / Android 7.1, and newer Fire OS devices.
It does not work on Vega OS devices.

---

## One-time setup (about 30 minutes)

You will do these steps in order:

- **A.** GitHub: builds the app and hosts the sign-in return page.
- **B.** Google Cloud: creates the app's sign-in credentials.
- **C.** Install on the Fire TV.
- **D.** First run.

### A. GitHub

1. Create a free account at https://github.com/signup.
2. Create a new **public** repository named `tv-photos`: click **+** (top right), then **New repository**.
   It must be public, because free GitHub Pages and download links need that.
3. Add this project's files to the repository (Claude can push them for you once the repo exists).
4. In the repository, go to **Settings → Pages**. Under "Build and deployment" choose
   **Source: Deploy from a branch**, **Branch: `main`**, folder **`/docs`**, then **Save**.
   After a minute or two, `https://YOUR-USERNAME.github.io/tv-photos/` shows a small "TV Photos" page.
   Your **redirect URI** is:

   `https://YOUR-USERNAME.github.io/tv-photos/callback.html`

5. Go to the **Actions** tab. A "Build APK" run starts on every change, or you can start one with
   **Run workflow**. When it finishes (green check), the app is at:

   `https://github.com/YOUR-USERNAME/tv-photos/releases/latest/download/tv-photos.apk`

### B. Google Cloud (on your Mac)

1. Go to https://console.cloud.google.com and sign in with the Google account that has your photos.
   Accept the terms if asked. No billing or credit card is needed for this.
2. Create a project: click the project picker at the top, then **New project**. Name it `TV Photos`
   and click **Create**. Make sure it is the selected project.
3. Turn on the API: go to **APIs & Services → Library**, search **Photos Picker API**, open it and
   click **Enable**.
4. Set up the consent screen: go to **Google Auth Platform** (also listed as "OAuth consent screen")
   and click **Get started**.
   - App name: `TV Photos`. User support email: your email.
   - Audience: **External**.
   - Contact email: your email. Agree, then **Create**.
5. Add yourself as a tester: go to **Audience → Test users → Add users**, enter your Gmail address,
   then **Save**. Add family members here later, up to 100.
6. Create the sign-in client: go to **Clients → Create client**.
   - Application type: **Web application**. Name: `TV Photos`.
   - **Authorized redirect URIs → Add URI**, paste the redirect URI from step A4
     (`https://YOUR-USERNAME.github.io/tv-photos/callback.html`).
   - Click **Create**. Copy the **Client ID** and **Client secret** into a note. You'll paste them
     on your iPhone in step D.

> **Note on the 7-day sign-in limit:** Google's docs say that while the app's publishing status
> is **Testing**, sign-ins expire after 7 days. The TV app then shows the sign-in QR code again
> and you re-scan it. To avoid that, go to **Audience** and click **Publish app**
> (status "In production"). Google then shows a "Google hasn't verified this app" warning at
> sign-in. Tap **Advanced → Go to TV Photos** to continue.
> I could not confirm from Google's docs whether this scope requires a formal verification once
> published, so start in Testing and switch only if the weekly sign-in bothers you.

### C. Install on the Fire TV (Downloader)

1. In Downloader, enter:
   `https://github.com/YOUR-USERNAME/tv-photos/releases/latest/download/tv-photos.apk`
2. Install. Later builds install over the old one with the same URL.

### D. First run

1. Open **TV Photos** on the Fire TV. It shows a QR code, an address like `http://192.168.1.23:8765/`
   and a 6-digit PIN.
2. Scan it with your iPhone camera (the QR code includes the PIN; if you type the address instead,
   enter the PIN when asked). Your iPhone must be on the same Wi-Fi as the TV.
3. Paste the **Client ID** and **Client secret** (the redirect URI is filled in already), then tap **Save**.
   (This is a one-time step. The values are stored only on the TV.)
4. Tap **Sign in with Google**, choose your account and allow access. Your iPhone returns to a
   "You're signed in" page and the TV switches to its home screen.
5. On the TV choose **Pick photos and videos**, scan the new QR code, pick items in Google
   Photos and tap **Done**. The TV loads them by itself.

---

## Using it

| Where | Remote button | Does |
|---|---|---|
| Home / grid | Add more | Pick more items and add them to the current set (duplicates are skipped) |
| Home / grid | Pick new set | Pick items that replace the current set |
| Home | Browse grid / Slideshow | Open the grid or start the slideshow |
| Home | Slideshow photo time | Cycles 5 / 8 / 15 / 30 / 60 seconds per photo |
| Viewer | ◀ ▶ | Previous / next |
| Viewer | OK or Play/Pause | Pause / resume (slideshow and video) |
| Viewer | ⏪ ⏩ | Skip a video back or forward 10 s (shows the progress bar with elapsed and remaining time) |
| Viewer | ▲ ▼ | Show position and file name |

In the slideshow, each video plays to the end with sound, then the next item starts.
A spinner shows while a photo or video is loading. The video progress bar appears when a video
starts, when you skip, and while paused.

**Showing an album:** Google's picker returns individual items, not albums. In the picker on your
iPhone, search for the album's name, then select its photos and videos.

**Add more** adds a new pick to your set, for example one album at a time. **Pick new set** replaces it.

## Sharing with family

Each family member needs:

- To be added as a **test user** (step B5).
- To run **Sign in again / setup** on their own Fire TV.

The client ID and secret are the same for everyone.

## Known limits

- Google's media links last about 60 minutes. The app refreshes them automatically while the
  pick sessions are still valid. Each pick (including each "Add more") is its own Google session.
  When Google ends a session, only that pick's items are removed and the TV says how many. When
  all of them have ended, the app asks you to pick again.
  I could not find in Google's docs exactly how long a session lasts.
- The setup page on the TV (`http://TV-IP:8765/`) is only open while the sign-in screen is
  showing, and it needs the 6-digit PIN shown on the TV. The QR code already includes the PIN.
  After 5 wrong PINs the page locks until you reopen the sign-in screen.
- The client secret travels from your iPhone to the TV over your home Wi-Fi without encryption,
  once, during setup. Do the setup on a Wi-Fi network you trust.
- The signing key (`app/tvphotos.keystore`) is in the repository, so updates install over older
  versions. Someone with the key could build an app that installs over yours, but only by
  sideloading it onto your TV.
