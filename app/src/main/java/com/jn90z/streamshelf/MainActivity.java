package com.jn90z.streamshelf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.*;
import java.io.ByteArrayInputStream;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.util.LruCache;

public final class MainActivity extends Activity {
    private static final int BACKGROUND = 0xff0d1421;
    private static final int PANEL = 0xff1a263a;
    private static final int ACCENT = 0xff84ebca;
    private static final int MUTED = 0xffb3c2d7;
    private static final String[] LABELS = {"Movies", "TV Shows", "Anime", "Sports"};
    private static final String[] PATHS = {"movies", "tv-shows", "anime", "sports"};

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService artwork = Executors.newFixedThreadPool(4);
    private final LruCache<String, Bitmap> thumbnails = new LruCache<>(64);
    private LinearLayout root, rows;
    private ScrollView catalogScroll;
    private final java.util.Map<ImageView, Catalog.Entry> pendingPosters = new java.util.LinkedHashMap<>();
    private volatile int posterGeneration;
    private boolean tv;
    private TextView status;
    private EditText search;
    private org.jsoup.nodes.Document providerDocument;
    private String providerQuery = "";
    private List<Catalog.Entry> providerResults;
    private Runnable searchPageReady;
    private List<Catalog.Entry> entries;
    private Catalog.Entry source;
    private int category, requestId;
    private WebView browser;
    private VideoView video;
    private boolean showingCatalog;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenCallback;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        android.app.UiModeManager mode = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        tv = mode.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            getPackageManager().hasSystemFeature("amazon.hardware.fire_tv");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE |
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        showCatalog(null);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void focusStyle(View view, int color, int radius) {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        GradientDrawable focused = shape(color, radius);
        focused.setStroke(dp(3), ACCENT);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[0], shape(color, radius));
        view.setBackground(states);
    }

    private TextView label(String value, int size, int color) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private Button button(String value, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setTextColor(ACCENT);
        focusStyle(button, PANEL, 8);
        button.setOnClickListener(listener);
        return button;
    }

    private void setScreen() {
        showingCatalog = false;
        searchPageReady = null;
        posterGeneration++;
        pendingPosters.clear();
        closeBrowser();
        closeVideo();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);
    }

    private void showCatalog(Catalog.Entry selected) {
        if (source != selected) {
            providerDocument = null;
            providerQuery = "";
            providerResults = null;
        }
        source = selected;
        entries = null;
        int currentRequest = ++requestId;
        setScreen();
        showingCatalog = true;
        root.setPadding(dp(tv ? 32 : 16), dp(tv ? 20 : 12), dp(tv ? 32 : 16), 0);
        TextView heading = label(selected == null ? "StreamShelf" : selected.title, 29, Color.WHITE);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(heading);
        if (selected == null) {
            TextView subtitle = label("Browse streaming sources", 15, MUTED);
            root.addView(subtitle);
            HorizontalScrollView strip = new HorizontalScrollView(this);
            strip.setHorizontalScrollBarEnabled(false);
            LinearLayout tabs = new LinearLayout(this);
            for (int index = 0; index < LABELS.length; index++) {
                final int tab = index;
                Button tabButton = button(LABELS[index], view -> {
                    if (category != tab) {
                        category = tab;
                        showCatalog(null);
                    }
                });
                if (category == index) focusStyle(tabButton, 0xff30465b, 8);
                tabs.addView(tabButton);
            }
            strip.addView(tabs);
            root.addView(strip);
        } else {
            LinearLayout actions = new LinearLayout(this);
            actions.addView(button("‹ Sources", view -> showCatalog(null)));
            actions.addView(button("Open site", view -> openPage(selected.title, selected.url)));
            root.addView(actions);
        }

        search = new EditText(this);
        search.setSingleLine();
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(MUTED);
        search.setHint(selected == null ? "Filter sources" : "Search " + selected.title);
        if (selected != null) search.setText(providerQuery);
        search.setPadding(dp(12), 0, dp(12), 0);
        focusStyle(search, PANEL, 12);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        if (tv) {
            search.setOnKeyListener((view, code, event) -> {
                if (code != android.view.KeyEvent.KEYCODE_DPAD_CENTER &&
                    code != android.view.KeyEvent.KEYCODE_ENTER) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
                return true;
            });
        }
        search.setOnEditorActionListener((view, action, event) -> {
            boolean enter = event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER;
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH && !enter) return false;
            if (enter && event.getAction() != android.view.KeyEvent.ACTION_UP) return true;
            if (selected != null) {
                submitProviderSearch();
                return true;
            }
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(search.getWindowToken(), 0);
            View next = search.focusSearch(View.FOCUS_DOWN);
            if (next != null) next.requestFocus();
            return true;
        });
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        if (selected != null) searchRow.addView(button("Search", view -> submitProviderSearch()));
        root.addView(searchRow);
        status = label("Loading…", 14, MUTED);
        status.setPadding(0, dp(12), 0, dp(8));
        root.addView(status);
        ScrollView scroll = new ScrollView(this);
        catalogScroll = scroll;
        scroll.setFocusable(false);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> loadVisiblePosters());
        scroll.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> loadVisiblePosters());
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { if (selected == null) renderRows(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        if (selected != null && providerResults != null) {
            entries = providerResults;
            renderRows();
            return;
        }
        String url = selected == null ? Catalog.DIRECTORY + PATHS[category] : selected.url;
        network.submit(() -> {
            try {
                org.jsoup.nodes.Document document = Catalog.fetch(url);
                List<Catalog.Entry> result = selected == null ? Catalog.sources(document) : Catalog.videos(document);
                runOnUiThread(() -> {
                    if (currentRequest != requestId || isFinishing()) return;
                    if (selected != null) providerDocument = document;
                    entries = result;
                    renderRows();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (currentRequest != requestId || isFinishing()) return;
                    status.setText(selected == null ? "Couldn’t load the directory." : "Couldn’t read this site’s listings. Try Open site.");
                    rows.addView(button("Retry", view -> showCatalog(selected)));
                });
            }
        });
    }

    private void submitProviderSearch() {
        Catalog.Entry selected = source;
        if (selected == null) return;
        providerQuery = search.getText().toString().trim();
        providerResults = null;
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(search.getWindowToken(), 0);
        if (providerQuery.isEmpty()) {
            showCatalog(selected);
            return;
        }

        String query = providerQuery;
        String url = Catalog.searchUrl(selected.url, providerDocument, query, category == 1);
        openPage("Search " + selected.title, url.isEmpty() ? selected.url : url);
        WebView searchBrowser = browser;
        TextView progress = label("Searching for “" + query + "”…", 14, MUTED);
        root.addView(progress, 1);
        searchPageReady = () -> {
            if (url.isEmpty()) fillProviderSearch(searchBrowser, query, progress, 8);
            else collectSearchResults(searchBrowser, selected, progress, 14);
        };
    }

    private void collectSearchResults(WebView view, Catalog.Entry selected, TextView progress, int retries) {
        if (browser != view || !Catalog.sameSite(Catalog.host(selected.url), Catalog.host(view.getUrl() == null ? "" : view.getUrl()))) return;
        boolean bingeBang = Catalog.sameSite("bingebang.sx", Catalog.host(selected.url));
        String selector = bingeBang ? "a.card[data-type][data-title][href]" : "main a[href], [role=main] a[href]";
        String script = "(function(){return Array.from(document.querySelectorAll('" + selector + "')).filter(function(a){" +
            "return a.querySelector('.card-title,img')||/\\/(watch|movie|tv|episode|film)\\//i.test(a.pathname);" +
            "}).slice(0,300).map(function(a){var c=a.cloneNode(true),t=c.querySelector('.card-title')," +
            "p=a.querySelector('.card-thumb-img');if(t)c.title=t.textContent.trim();" +
            "if(a.dataset.poster&&a.dataset.poster.charAt(0)==='/'){var j=document.createElement('img');" +
            "j.src='https://image.tmdb.org/t/p/w342'+a.dataset.poster;c.appendChild(j);}" +
            "if(p&&!c.querySelector('img')){var bg=getComputedStyle(p).backgroundImage;" +
            "if(bg.slice(0,5)==='url(\"'){var i=document.createElement('img');i.src=bg.slice(5,-2);c.appendChild(i);}}" +
            "return c.outerHTML;}).join('');})()";
        view.evaluateJavascript(script, value -> {
            if (browser != view || value == null) return;
            try {
                Object html = new org.json.JSONTokener(value).nextValue();
                if (html instanceof String) {
                    List<Catalog.Entry> results = Catalog.videos(org.jsoup.Jsoup.parse((String) html, view.getUrl()));
                    if (!results.isEmpty()) {
                        providerResults = results;
                        showCatalog(selected);
                        return;
                    }
                }
            } catch (org.json.JSONException ignored) {
                // Leave the provider's search page available.
            }
            if (retries > 0) view.postDelayed(() -> collectSearchResults(view, selected, progress, retries - 1), 450);
            else progress.setText("Showing the provider’s search page");
        });
    }

    private void fillProviderSearch(WebView view, String query, TextView progress, int retries) {
        if (browser != view || !Catalog.sameSite(Catalog.host(source.url), Catalog.host(view.getUrl() == null ? "" : view.getUrl()))) return;
        String script = "(function(){var inputs=document.querySelectorAll('input[type=search],input[name=q],input[name=search],input[name=keyword],input[placeholder*=Search i]');" +
            "var i=Array.from(inputs).find(function(e){return e.offsetWidth&&e.offsetHeight&&!e.disabled;});" +
            "if(!i)return false;i.focus();Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(i," +
            org.json.JSONObject.quote(query) + ");i.dispatchEvent(new Event('input',{bubbles:true}));" +
            "if(i.form){if(i.form.requestSubmit)i.form.requestSubmit();else{var b=i.form.querySelector('[type=submit]');if(b)b.click();}}return true;})()";
        view.evaluateJavascript(script, value -> {
            if (browser != view) return;
            if ("true".equals(value)) progress.setText("Showing the provider’s search page");
            else if (retries > 0) view.postDelayed(() -> fillProviderSearch(view, query, progress, retries - 1), 450);
            else progress.setText("Open the provider’s search to enter “" + query + "”");
        });
    }

    private void renderRows() {
        if (entries == null) return;
        posterGeneration++;
        pendingPosters.clear();
        View previous = getCurrentFocus();
        Object focusKey = previous == null ? null : previous.getTag();
        rows.removeAllViews();
        if (entries.isEmpty()) {
            status.setText(source == null ? "No sources found." : "No title cards found. Try Open site.");
            return;
        }

        String query = source == null ? search.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        int count = 0;
        boolean isSource = source == null;
        int width = getResources().getConfiguration().screenWidthDp - (tv ? 64 : 32);
        int columns = Math.max(2, Math.min(6, width / (tv ? 150 : 130)));
        int posterHeight = Math.max(80, (width / columns - 8) * 3 / 2);
        LinearLayout posterRow = null;
        for (Catalog.Entry entry : entries) {
            if (!entry.title.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!isSource) {
                if (count % columns == 0) {
                    posterRow = new LinearLayout(this);
                    posterRow.setWeightSum(columns);
                    rows.addView(posterRow);
                }
                View tile = addPoster(posterRow, entry, posterHeight);
                if (entry.url.equals(focusKey)) tile.requestFocus();
                count++;
                continue;
            }
            count++;
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            focusStyle(card, PANEL, 12);
            card.setFocusable(true);
            card.setOnClickListener(view -> showCatalog(entry));
            LinearLayout copy = new LinearLayout(this);
            copy.setOrientation(LinearLayout.VERTICAL);
            TextView title = label(entry.title, 17, Color.WHITE);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            copy.addView(title);
            copy.addView(label(Catalog.host(entry.url), 13, MUTED));
            card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(label("›", 25, ACCENT));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(8);
            rows.addView(card, params);
        }
        catalogScroll.post(this::loadVisiblePosters);
        status.setText(count == 0 ? "No matches." : count + (source == null ? " sources" : " titles"));
    }

    private View addPoster(LinearLayout row, Catalog.Entry entry, int posterHeight) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackground(shape(PANEL, 10));
        tile.setClipToOutline(true);
        tile.setFocusable(true);
        tile.setTag(entry.url);
        tile.setOnClickListener(view -> checkTitle(entry));
        android.graphics.drawable.StateListDrawable outline = new android.graphics.drawable.StateListDrawable();
        GradientDrawable focused = shape(Color.TRANSPARENT, 10);
        focused.setStroke(dp(3), ACCENT);
        outline.addState(new int[]{android.R.attr.state_focused}, focused);
        tile.setForeground(outline);

        ImageView poster = new ImageView(this);
        poster.setBackgroundColor(0xff222f43);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(poster, new LinearLayout.LayoutParams(-1, dp(posterHeight)));
        pendingPosters.put(poster, entry);

        TextView title = label(entry.title, 14, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(9), 0, dp(9), 0);
        tile.addView(title, new LinearLayout.LayoutParams(-1, dp(54)));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(0, 0, dp(8), dp(10));
        row.addView(tile, params);
        return tile;
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (showingCatalog && source != null) renderRows();
    }

    private void loadVisiblePosters() {
        if (!showingCatalog || catalogScroll == null || !catalogScroll.isShown()) return;
        android.graphics.Rect visible = new android.graphics.Rect();
        java.util.Iterator<java.util.Map.Entry<ImageView, Catalog.Entry>> iterator = pendingPosters.entrySet().iterator();
        while (iterator.hasNext()) {
            java.util.Map.Entry<ImageView, Catalog.Entry> poster = iterator.next();
            if (poster.getKey().getGlobalVisibleRect(visible)) {
                loadThumbnail(poster.getValue(), poster.getKey());
                iterator.remove();
            }
        }
    }

    private void loadThumbnail(Catalog.Entry entry, ImageView poster) {
        Bitmap cached = thumbnails.get(entry.url);
        if (cached != null) {
            poster.setImageBitmap(cached);
            return;
        }
        int generation = posterGeneration;
        artwork.submit(() -> {
            if (generation != posterGeneration) return;
            Bitmap bitmap = downloadThumbnail(entry.image, entry.url);
            if (bitmap == null && generation == posterGeneration) {
                try {
                    String alternative = Catalog.pageArtwork(entry.url);
                    if (!alternative.equals(entry.image)) bitmap = downloadThumbnail(alternative, entry.url);
                } catch (Exception ignored) {
                    // Leave the placeholder when artwork is unavailable.
                }
            }
            if (bitmap != null) {
                thumbnails.put(entry.url, bitmap);
                Bitmap result = bitmap;
                runOnUiThread(() -> {
                    if (generation == posterGeneration) poster.setImageBitmap(result);
                });
            }
        });
    }

    private Bitmap downloadThumbnail(String image, String page) {
        for (int redirect = 0; redirect < 4; redirect++) {
            if (Catalog.host(image).isEmpty() || Catalog.blocked(image)) return null;
            HttpsURLConnection connection = null;
            try {
                connection = (HttpsURLConnection) new URL(image).openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Referer", page);
                int code = connection.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) return null;
                    image = new URL(new URL(image), location).toString();
                    continue;
                }
                if (code != 200) return null;
                try (java.io.InputStream input = connection.getInputStream()) {
                    byte[] bytes = new byte[2 * 1024 * 1024];
                    int length = 0, read;
                    while (length < bytes.length && (read = input.read(bytes, length, bytes.length - length)) > 0) {
                        length += read;
                    }
                    if (length == bytes.length) return null;
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, length, options);
                    if (options.outWidth <= 0 || options.outHeight <= 0) return null;
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 320) {
                        options.inSampleSize *= 2;
                    }
                    options.inJustDecodeBounds = false;
                    return BitmapFactory.decodeByteArray(bytes, 0, length, options);
                }
            } catch (Exception ignored) {
                return null;
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        return null;
    }

    private void checkTitle(Catalog.Entry entry) {
        int currentRequest = ++requestId;
        setScreen();
        root.setPadding(dp(16), dp(12), dp(16), 0);
        root.addView(button("‹ Titles", view -> showCatalog(source)));
        root.addView(label(entry.title, 24, Color.WHITE));
        TextView feedback = label("Checking video links…", 15, MUTED);
        root.addView(feedback);
        network.submit(() -> {
            org.jsoup.nodes.Document document = null;
            try {
                if (!Catalog.looksLikeVideo(entry.url)) document = Catalog.fetch(entry.url);
            } catch (Exception ignored) {
                // The browser can still handle pages requiring JavaScript or a session.
            }
            List<String> verified = Catalog.playableLinks(entry.url, document);
            String playerPage = Catalog.providerPlayer(document, entry.url);
            runOnUiThread(() -> {
                if (currentRequest != requestId || isFinishing()) return;
                if (verified.isEmpty() && !Catalog.looksLikeVideo(entry.url)) {
                    openPage(entry.title, playerPage);
                    return;
                }
                feedback.setText(verified.isEmpty() ? "This video link is unavailable." :
                    verified.size() == 1 ? "1 video link passed the check." :
                        verified.size() + " video links passed the check.");
                for (int i = 0; i < verified.size(); i++) {
                    String link = verified.get(i);
                    root.addView(button("Play " + (i + 1) + " · " + Catalog.host(link),
                        view -> playVideo(entry, link)));
                }
                if (!verified.isEmpty() && !Catalog.looksLikeVideo(entry.url)) {
                    root.addView(button("Open provider player", view -> openPage(entry.title, playerPage)));
                }
            });
        });
    }

    private void playVideo(Catalog.Entry entry, String link) {
        ++requestId;
        setScreen();
        root.addView(button("‹ Video links", view -> checkTitle(entry)));
        video = new VideoView(this);
        root.addView(video, new LinearLayout.LayoutParams(-1, 0, 1));
        MediaController controls = new MediaController(this);
        video.setMediaController(controls);
        video.setOnErrorListener((player, what, extra) -> {
            Toast.makeText(this, "This link passed the check but couldn’t play.", Toast.LENGTH_LONG).show();
            return true;
        });
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        if (!link.equals(entry.url)) headers.put("Referer", entry.url);
        video.setVideoURI(android.net.Uri.parse(link), headers);
        video.start();
    }

    private void closeVideo() {
        if (video == null) return;
        video.stopPlayback();
        video = null;
    }

    private void openPage(String title, String url) {
        if (Catalog.host(url).isEmpty() || Catalog.blocked(url)) return;
        ++requestId;
        setScreen();
        String siteHost = Catalog.host(url);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.addView(button("‹ Back", view -> showCatalog(source)));
        TextView titleView = label(title, 16, Color.WHITE);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(toolbar);
        browser = new WebView(this);
        browser.setBackgroundColor(BACKGROUND);
        browser.getSettings().setJavaScriptEnabled(true);
        browser.getSettings().setDomStorageEnabled(true);
        browser.getSettings().setSupportMultipleWindows(true);
        browser.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        browser.getSettings().setAllowFileAccess(false);
        browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String next = request.getUrl().toString();
                return Catalog.host(next).isEmpty() || Catalog.blocked(next)
                    || (request.isForMainFrame() && !Catalog.sameSite(siteHost, Catalog.host(next)));
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String address = request.getUrl().toString();
                boolean redirect = request.isForMainFrame() && !Catalog.sameSite(siteHost, Catalog.host(address));
                if (Catalog.blocked(address) || redirect) {
                    return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override public void onPageFinished(WebView view, String address) {
                if (browser != view || !Catalog.sameSite(siteHost, Catalog.host(address))) return;
                Runnable ready = searchPageReady;
                searchPageReady = null;
                if (ready != null) ready.run();
            }

            @Override public void onPageStarted(WebView view, String address, Bitmap icon) {
                if (!Catalog.sameSite(siteHost, Catalog.host(address))) {
                    view.stopLoading();
                    Toast.makeText(MainActivity.this, "Redirect blocked", Toast.LENGTH_SHORT).show();
                }
            }
        });
        browser.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreen != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                fullscreen = view;
                fullscreenCallback = callback;
                root.setVisibility(View.GONE);
                addContentView(view, new WindowManager.LayoutParams(-1, -1));
                getWindow().getDecorView().setSystemUiVisibility(5894);
            }

            @Override public void onHideCustomView() { closeFullscreen(); }
        });
        root.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        browser.loadUrl(url);
    }

    private void closeFullscreen() {
        if (fullscreen == null) return;
        ((android.view.ViewGroup) fullscreen.getParent()).removeView(fullscreen);
        fullscreen = null;
        root.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(0);
        WebChromeClient.CustomViewCallback callback = fullscreenCallback;
        fullscreenCallback = null;
        callback.onCustomViewHidden();
    }

    private void closeBrowser() {
        closeFullscreen();
        if (browser == null) return;
        root.removeView(browser);
        browser.stopLoading();
        browser.destroy();
        browser = null;
    }

    @Override public void onBackPressed() {
        if (fullscreen != null) closeFullscreen();
        else if (browser != null && browser.canGoBack()) browser.goBack();
        else if (browser != null || video != null || (source != null && !showingCatalog)) showCatalog(source);
        else if (source != null) showCatalog(null);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        ++requestId;
        closeBrowser();
        closeVideo();
        network.shutdownNow();
        artwork.shutdownNow();
        super.onDestroy();
    }
}
