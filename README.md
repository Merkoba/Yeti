<img src="docs/yeti.svg" width="150" align="right" alt="The yeti">

# Yeti

A dark, comfortable Hacker News reader for Android phones.

The Y is for Y Combinator. The rest is for the yeti, who lives in the empty screens, eats code while things load, and is mostly harmless.

A story is one thing with two pages: the article and its discussion, one tap apart. There are no ads, no tracking and no background activity. Nothing refreshes unless you ask.

![Stories, an article, a discussion and the hiring board, with sample content](docs/screens.png)

## Features

### Browse

- Every section of the site: **Top**, **New**, **Best**, **Ask**, **Show**, **Jobs** and **Comments**
- **Rising** shows the fastest climbers of the last eight hours
- **Missed** shows the best of what you haven't read, since last time or over a day, week, month or year
- **Archive** opens the top stories of any day since 2007
- An orange bar beside a story shows how fast it is climbing, and a purple **+12** counts comments added since you read it

### Read

- **Reader view** turns articles into clean text. Switch a site to its original page once and Yeti remembers. Or have everything open as web pages, or in your own browser
- Sans serif titles and comments, and serif articles. Or choose Literata, Figtree, Atkinson Hyperlegible or your system font for each, with size, line spacing and margins
- Three dark shades: Dusk, Night and Black
- Stories you open are dimmed in the lists and collected under **Library > Read**, so you can find them again
- Yeti remembers where you stopped, in the article and in the discussion
- **Take offline** packs 30 articles and their discussions. Saved stories are kept offline too

### Follow a discussion

- The **stepper** jumps between threads. Tap its label to step through new comments, the author's replies, links or a word instead
- The **map** on the right edge shows the whole thread, with matches in orange and new comments in purple. Drag it to travel
- The poster's own comments are tinted, and marked on the map
- Fold the whole thread you're in with the button on the stepper, or hold a comment to fold its branch. Folds are kept, and show how many new comments are inside
- **Top comments only** folds every thread to its first comment
- Copy the thread's link with one tap, or the whole thread as text from the menu

### Hiring

The monthly **Who is hiring?**, **Who wants to be hired?** and **Freelancer?** threads, as a job board. Step through the months, star posts, and filter them:

| Filter | Finds posts with |
|---|---|
| `rust remote` | Both words |
| `rust/go` | Either word |
| `-crypto` | No mention of it |
| `"site reliability"` | That exact phrase |

### Search

Newest first, always. Stories or comments, over any time span.

| Search | What it does |
|---|---|
| `by:pg` | Posts by one person |
| `site:lwn.net` | Stories from one website |
| `#8863` | Opens that item |
| A pasted link | Every time it was discussed |

You can also share a link to Yeti from another app to find its discussions.

### Open links from other apps

Yeti can open Hacker News links: items, sections, days, users and sites. Android only lets a site's owner claim its links automatically, so you have to allow it once. **Settings > Open Hacker News links in Yeti** takes you there. Back then returns to the app you came from.

### Post

Log in to vote, comment and submit. You log in on Hacker News's own page, so Yeti never sees your password. Unfinished replies are kept as drafts.

## Gestures

| Gesture | Action |
|---|---|
| Tap a title | Open the article |
| Tap a comment count | Open the discussion |
| Hold a story | Preview its top comments, save or hide it |
| Tap a folded comment | Unfold it |
| Hold a comment | Vote, reply, fold, copy, go to its parent |
| Volume keys | Turn pages in an article, step in a discussion |

## Good to know

- Hacker News has no official way to post from apps. Yeti uses the website's own forms, so a change to the site can break voting and posting until Yeti is updated.
- Some sites block readers or need JavaScript. Yeti offers the original page instead.
- An opened discussion stays as it was until you refresh it, unless the list already shows newer comments.

## Install

Download the APK from the [latest release](https://github.com/Merkoba/Yeti/releases/latest) and open it on your phone. Yeti needs Android 8.0 or newer.

New versions install over the old one and keep what you've saved.

## Build

You need JDK 17 or newer and the Android SDK with platform 36.

1. Create `local.properties` in the project root with the path to your SDK:

   ```properties
   sdk.dir=/path/to/android-sdk
   ```

2. Build and install a debug version on a connected phone:

   ```sh
   ./gradlew :app:installDebug
   ```

### Tests

```sh
./gradlew :app:testDebugUnitTest
```

They run against a small fake Hacker News, so they need no account or connection. `ScreensTest` leaves pictures of the app in `app/build/screens`. To also check the real services:

```sh
LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*LiveTest'
```

### Release builds

```sh
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with a debug key unless these two files are in the project root:

- `yeti.keystore`: a keystore containing a key with the alias `yeti`
- `keystore.properties`: one line, `password=...`, used for both the keystore and the key

Git ignores both. The originals are in the `yeti` folder of the private `madprops/keys` repository. Android only installs an update signed with the same key as the installed app.

GitHub builds and publishes every new version as a [release](https://github.com/Merkoba/Yeti/releases) with its APK. The steps are in [AGENTS.md](AGENTS.md), and the changes in [CHANGELOG.md](CHANGELOG.md).

### Emulator

Don't test on an Android emulator or virtual machine. It isn't necessary and it is too slow, especially in cloud sessions, so skip it: build the APK and try it on a real phone instead. The tests above don't need an emulator, so still run them.

## How it's made

Yeti is written in Kotlin with Jetpack Compose. It uses OkHttp for the network, jsoup to read HTML, and Coil for pictures. Stories come from the official Hacker News API, and searches and whole threads from Algolia's.

| File | What it does |
|---|---|
| `data/Api.kt` | Talks to both APIs and puts replies in Hacker News's order |
| `data/Reader.kt` | Finds the article in a page and splits HTML into readable blocks |
| `data/Hiring.kt` | Reads job posts and filters them |
| `data/Account.kt` | Voting, replying and submitting |
| `data/Store.kt`, `data/Repo.kt` | What you've read and saved, and the offline copies |
| `ui/StoryScreen.kt` | The two pages of a story |
| `ui/Talk.kt` | Discussions, the stepper and the map |
| `ui/Feed.kt`, `ui/HiringPage.kt`, `ui/SearchPage.kt`, `ui/Library.kt` | The other screens |
| `ui/Mascot.kt` | The yeti. Poke him |

The bundled fonts are under the [SIL Open Font License](docs/fonts).

## License

Yeti is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3, as published by the Free Software Foundation. It comes with no warranty. See [LICENSE](LICENSE) for the full text.
