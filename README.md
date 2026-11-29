# StreamShelf

StreamShelf is an Android browser for the BestFreeStreaming.org directory. Browse the Movies, TV Shows, Anime, and Sports categories, pick a source, and filter the titles found on that source's landing page. Tap a title to check direct video links and play those that return recognizable MP4, WebM, or HLS data. If a title page exposes no direct streams that pass, StreamShelf opens its provider player in the in-app browser. BingeBang uses the play link published on the title page and keeps its normal session and verification flow. Browsing a source shows an adaptive poster grid. The check confirms the response starts with media or a playlist. Playback can still fail if a playlist segment is unavailable, a link expires, or Android cannot decode the stream. Use **Open site** to browse sources whose listings are dynamically rendered.

The catalog parser uses HTTPS and looks for thumbnail and watch-page links in server-rendered HTML. It supports common lazy-loaded image attributes and displays a placeholder when artwork is unavailable. The player browser blocks new windows, top-level cross-site navigation, third-party cookies, and requests to a list of known ad domains. Same-site ads and ads inserted into video can still appear. Playback depends on the source and its player.

## Build

Use JDK 17, Gradle 8.9, and Android SDK Platform 35.

```sh
gradle assembleDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Android 6.0 or newer is required.

## GitHub Actions

The **Android APK** workflow builds and verifies a debug APK on pushes to and pull requests targeting `main` or `develop`. To build manually, open [Actions → Android APK](https://github.com/jn90z/Best-free-streaming/actions/workflows/android.yml) and select **Run workflow**. Open the completed run and download the **StreamShelf-debug** artifact, then extract `app-debug.apk`.

Title artwork loads as cards scroll into view. When a catalog card has no usable image, StreamShelf checks the title page for its published poster or preview image.

The grid adapts to portrait and landscape. On Fire TV, use the directional pad to move focus and Select to open a card or bring up the keyboard in the search field. The in-app browser uses the provider's own player controls, whose remote support varies by site.

Provider search is submitted with the **Search** button or the keyboard's search action. BingeBang's Movies and TV Shows categories query their respective catalogs. Providers with recognizable GET search forms open their search result pages, and when title cards can be read they appear in the app's grid. For other sites, StreamShelf tries to fill the visible provider search box and leaves the page open when the site needs interaction.
