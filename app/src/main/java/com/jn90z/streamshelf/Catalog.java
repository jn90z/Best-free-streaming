package com.jn90z.streamshelf;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class Catalog {
    static final String DIRECTORY = "https://www.bestfreestreaming.org/sites/";
    private static final String[] AD_HOSTS = {
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "adnxs.com", "popads.net", "popcash.net",
        "propellerads.com", "exoclick.com", "trafficjunky.net", "adsterra.com",
        "hilltopads.net", "onclickads.net", "adform.net", "taboola.com", "outbrain.com"
    };
    private static final String[] DIRECTORY_UTILITIES = {
        "bestfreestreaming.org", "sucuri.net", "virustotal.com", "themarkup.org",
        "httpstatus.io", "similarweb.com", "withgoogle.com", "whois.com",
        "reddit.com", "discord.com", "discord.gg", "github.com", "x.com",
        "twitter.com", "facebook.com", "youtube.com", "telegram.org", "t.me"
    };

    static final class Entry {
        final String title, url, image;
        Entry(String title, String url, String image) {
            this.title = title;
            this.url = url;
            this.image = image;
        }
    }

    static Document fetch(String url) throws Exception {
        return Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .timeout(12000).maxBodySize(3 * 1024 * 1024).get();
    }

    static List<Entry> sources(Document doc) {
        Map<String, Entry> results = new LinkedHashMap<>();
        for (Element link : doc.select("a[href]")) {
            String url = link.absUrl("href");
            String host = host(url);
            String title = link.text().trim();
            if (host.isEmpty() || blocked(url) || inDomains(host, DIRECTORY_UTILITIES)
                || title.isEmpty() || title.length() > 65) continue;
            if (title.toLowerCase(Locale.ROOT).matches(".*(report ads|check status|advertise|sponsor|privacy).*")) continue;
            results.putIfAbsent(host, new Entry(title, url, ""));
        }
        return new ArrayList<>(results.values());
    }

    static String searchUrl(String provider, Document doc, String query, boolean television) {
        if (sameSite("bingebang.sx", host(provider))) {
            return "https://bingebang.sx/explore?type=" + (television ? "tv" : "movie") + "&q=" + encode(query);
        }
        if (doc == null || !sameSite(host(provider), host(doc.location()))) return "";
        for (Element form : doc.select("form")) {
            if (!form.attr("method").isEmpty() && !form.attr("method").equalsIgnoreCase("get")) continue;
            Element input = form.selectFirst("input[type=search][name], input[name=q], input[name=s], input[name=search], input[name=keyword], input[name=query]");
            if (input == null) continue;
            String action = form.hasAttr("action") && !form.attr("action").isEmpty() ? form.absUrl("action") : doc.location();
            if (!sameSite(host(provider), host(action))) continue;
            action = action.split("#", 2)[0];
            StringBuilder url = new StringBuilder(action);
            url.append(action.contains("?") ? '&' : '?');
            for (Element hidden : form.select("input[type=hidden][name][value]:not([disabled])")) {
                url.append(encode(hidden.attr("name"))).append('=').append(encode(hidden.val())).append('&');
            }
            return url.append(encode(input.attr("name"))).append('=').append(encode(query)).toString();
        }
        return "";
    }

    private static String encode(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static List<Entry> videos(Document doc) {
        Map<String, Entry> results = new LinkedHashMap<>();
        String site = host(doc.location());
        Element featured = doc.selectFirst("script[data-hero-payload]");
        if (site.equals("bingebang.sx") && featured != null) {
            try {
                org.json.JSONArray items = new org.json.JSONArray(featured.data());
                for (int i = 0; i < items.length(); i++) {
                    org.json.JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    String title = first(item.optString("title"), item.optString("name"));
                    String url = URI.create(doc.location()).resolve(item.optString("url")).toString();
                    String poster = item.optString("poster_path");
                    if (!title.isEmpty() && sameSite(site, host(url)) && !url.equals(doc.location())) {
                        results.put(url, new Entry(title, url, poster.startsWith("/") ?
                            "https://image.tmdb.org/t/p/w342" + poster : ""));
                    }
                }
            } catch (org.json.JSONException | IllegalArgumentException ignored) {
                // Continue with the regular catalog links.
            }
        }
        for (Element link : doc.select("a[href]")) {
            String url = link.absUrl("href");
            if (!sameSite(site, host(url))) continue;
            String path = URI.create(url).getPath().toLowerCase(Locale.ROOT);
            if (path.isEmpty() || path.equals("/") || !link.select("img").isEmpty() &&
                path.matches("/(movies|tv|series|anime|home|sport|sports)/?")) continue;
            Element img = link.selectFirst("img");
            if (img == null && !path.matches(".*(/watch[-/]|/play/|/movie/|/tv/|/episode/|/film/|/stream/|\\.mp4$|\\.m3u8$).*")) continue;
            String title = first(link.attr("title"), img == null ? "" : img.attr("alt"), link.text());
            if (title.isEmpty() || title.length() > 160) continue;
            String image = img == null ? "" : first(img.absUrl("data-src"), img.absUrl("data-original"),
                img.absUrl("data-lazy-src"), img.absUrl("data-original-src"), img.absUrl("src"));
            if (url.equals(doc.location())) continue;
            results.putIfAbsent(url, new Entry(title, url, image));
            if (results.size() == 120) break;
        }
        return new ArrayList<>(results.values());
    }

    static String pageArtwork(String page) throws Exception {
        Document doc = fetch(page);
        if (!sameSite(host(page), host(doc.location()))) return "";
        return pageArtwork(doc);
    }

    static String pageArtwork(Document doc) {
        for (Element script : doc.select("script[type=application/ld+json]")) {
            try {
                org.json.JSONObject item = new org.json.JSONObject(script.data());
                String type = item.optString("@type");
                if (type.equals("Movie") || type.equals("TVSeries") || type.equals("TVEpisode")) {
                    String image = item.optString("image");
                    if (!host(image).isEmpty()) return image;
                }
            } catch (org.json.JSONException ignored) {
                // Other structured data may use a different shape.
            }
        }
        Element image = doc.selectFirst("meta[property=og:image], meta[name=twitter:image]");
        return image == null ? "" : image.absUrl("content");
    }

    static String providerPlayer(Document doc, String page) {
        if (doc == null || !sameSite(host(page), host(doc.location()))) return page;
        if (sameSite("bingebang.sx", host(page))) {
            String path = URI.create(page).getPath();
            if (path.startsWith("/movie/watch/") || path.startsWith("/tv/watch/")) {
                String expected = path.replace("/watch/", "/play/");
                for (Element anchor : doc.select("a[href]")) {
                    String link = anchor.absUrl("href");
                    if (sameSite(host(page), host(link)) && URI.create(link).getPath().equals(expected)) return link;
                }
            }
        }
        return page;
    }

    static List<String> playableLinks(String page, Document doc) {
        java.util.Set<String> candidates = new java.util.LinkedHashSet<>();
        if (looksLikeVideo(page)) {
            candidates.add(page);
        } else if (doc != null) {
            for (Element element : doc.select("video[src], video source[src], a[href], meta[property=og:video], meta[property=og:video:url], meta[property=og:video:secure_url]")) {
                String field = element.normalName().equals("meta") ? "content" :
                    element.normalName().equals("a") ? "href" : "src";
                String url = element.absUrl(field);
                if (!element.normalName().equals("a") || looksLikeVideo(url)) candidates.add(url);
                if (candidates.size() >= 6) break;
            }
        }

        List<String> playable = new ArrayList<>();
        for (String url : candidates) {
            if (!host(url).isEmpty() && !blocked(url) && respondsWithVideo(url, page)) playable.add(url);
        }
        return playable;
    }

    static boolean looksLikeVideo(String url) {
        if (host(url).isEmpty()) return false;
        return URI.create(url).getPath().toLowerCase(Locale.ROOT).matches(".*[.](mp4|webm|m3u8)$");
    }

    private static boolean respondsWithVideo(String address, String page) {
        javax.net.ssl.HttpsURLConnection connection = null;
        try {
            connection = (javax.net.ssl.HttpsURLConnection) new java.net.URL(address).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(2500);
            if (!address.equals(page)) connection.setRequestProperty("Referer", page);
            connection.setRequestProperty("Range", "bytes=0-1023");
            int status = connection.getResponseCode();
            if (status != 200 && status != 206) return false;
            String type = first(connection.getContentType() == null ? "" : connection.getContentType())
                .toLowerCase(Locale.ROOT);
            try (java.io.InputStream input = connection.getInputStream()) {
                byte[] prefix = new byte[8];
                int length = 0;
                while (length < prefix.length) {
                    int read = input.read(prefix, length, prefix.length - length);
                    if (read < 0) break;
                    length += read;
                }
                String header = new String(prefix, 0, length, java.nio.charset.StandardCharsets.US_ASCII);
                return header.startsWith("#EXTM3U") || header.endsWith("ftyp") ||
                    (length >= 4 && type.startsWith("video/webm") && (prefix[0] & 0xff) == 0x1a &&
                        (prefix[1] & 0xff) == 0x45 && (prefix[2] & 0xff) == 0xdf && (prefix[3] & 0xff) == 0xa3);
            }
        } catch (Exception e) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String first(String... strings) {
        for (String string : strings) if (!string.trim().isEmpty()) return string.trim();
        return "";
    }

    static String host(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) return "";
            return uri.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) { return ""; }
    }

    static boolean sameSite(String first, String second) {
        if (first.isEmpty() || second.isEmpty()) return false;
        return first.replaceFirst("^www\\.", "").equals(second.replaceFirst("^www\\.", ""));
    }

    static boolean blocked(String url) {
        return inDomains(host(url), AD_HOSTS);
    }

    private static boolean inDomains(String host, String[] domains) {
        for (String domain : domains) if (host.equals(domain) || host.endsWith("." + domain)) return true;
        return false;
    }
}
