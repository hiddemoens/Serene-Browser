package org.serene.android;

import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Desktop-compatible source definitions. Results are local suggestions, not synced pins. */
final class LiveFolders {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_ITEMS = 50;
    static final long DEFAULT_INTERVAL = 30 * 60 * 1000L;
    record Item(String id, String title, String url, String subtitle) {}

    private LiveFolders() {}

    static JSONObject rssConfig(String url) throws IOException {
        try {
            return config("rss", newState("url", webAddress(url).toString()).put("maxItems", 10).put("timeRange", 0));
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not encode feed settings", invalid);
        }
    }

    static JSONObject githubConfig(boolean pulls) {
        try {
            return config("github", newState("type", pulls ? "pull-requests" : "issues")
                    .put("options", new JSONObject().put("authorMe", false).put("assignedMe", true)
                            .put("reviewRequested", false).put("includeDrafts", true).put("repoExcludes", new JSONArray()))
                    .put("repos", new JSONArray()));
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not encode GitHub settings", invalid);
        }
    }

    static String itemId(String folder, String item) {
        return itemPrefix(folder) + UUID.nameUUIDFromBytes(item.getBytes(StandardCharsets.UTF_8));
    }

    static String itemPrefix(String folder) {
        return "live-folder:" + UUID.nameUUIDFromBytes(folder.getBytes(StandardCharsets.UTF_8)) + ":";
    }

    static boolean generated(String id) { return id.startsWith("live-folder:"); }

    private static JSONObject newState(String key, String value) {
        try {
            return new JSONObject().put(key, value).put("interval", DEFAULT_INTERVAL);
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not encode Live Folder source", invalid);
        }
    }

    private static JSONObject config(String type, JSONObject state) {
        try {
            return new JSONObject().put("type", type).put("state", state);
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not encode Live Folder source", invalid);
        }
    }

    static JSONObject state(JSONObject config) throws IOException {
        JSONObject state = config == null ? null : config.optJSONObject("state");
        if (state == null) throw new IOException("This Live Folder has no source settings");
        return state;
    }

    static URI webAddress(String address) throws IOException {
        try {
            URI uri = URI.create(address.trim());
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null || address.length() > 8192)
                throw new IllegalArgumentException();
            return uri;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Enter an HTTP or HTTPS address without embedded credentials");
        }
    }

    static List<Item> rss(String body, String address, JSONObject state, long now) throws IOException {
        if (body.length() > MAX_BYTES) throw new IOException("Feed exceeds the 5 MB limit");
        int limit = state.optInt("maxItems", 10);
        long range = state.optLong("timeRange", 0);
        if (limit < 1 || limit > MAX_ITEMS || range < 0) throw new IOException("Unsupported feed item limit or time range");
        Map<String, Item> items = new LinkedHashMap<>();
        Map<Integer, URI> bases = new LinkedHashMap<>();
        URI origin = webAddress(address);
        String root = "";
        boolean channel = false;
        boolean rootClosed = false;
        int itemDepth = -1;
        String title = "", link = "", id = "", date = "";
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
            parser.setInput(new StringReader(body));
            for (int event = parser.nextToken(); event != XmlPullParser.END_DOCUMENT; event = parser.nextToken()) {
                if (event == XmlPullParser.DOCDECL) throw new IOException("Feeds with document type declarations are not supported");
                int depth = parser.getDepth();
                String name = parser.getName();
                if (event == XmlPullParser.START_TAG) {
                    URI base = depth == 1 ? origin : bases.get(depth - 1);
                    String xmlBase = parser.getAttributeValue("http://www.w3.org/XML/1998/namespace", "base");
                    if (xmlBase != null) base = base.resolve(xmlBase);
                    bases.put(depth, base);
                    if (depth == 1) {
                        if (!root.isEmpty()) throw new IOException("The feed contains more than one root element");
                        root = name;
                        if (!root.equals("rss") && !root.equals("feed") && !root.equals("RDF"))
                            throw new IOException("The address did not return an RSS or Atom feed");
                    }
                    if (depth == 2 && "channel".equals(name)) channel = true;
                    if (itemDepth < 0 && (("feed".equals(root) && depth == 2 && "entry".equals(name))
                            || ("rss".equals(root) && depth == 3 && "item".equals(name))
                            || ("RDF".equals(root) && depth == 2 && "item".equals(name)))) {
                        itemDepth = depth;
                        title = link = id = date = "";
                    } else if (itemDepth > 0 && depth == itemDepth + 1) {
                        switch (name) {
                            case "title" -> title = elementText(parser);
                            case "id", "guid" -> id = elementText(parser);
                            case "link" -> {
                                String href = parser.getAttributeValue(null, "href");
                                String rel = parser.getAttributeValue(null, "rel");
                                if (href == null) {
                                    String text = elementText(parser).trim();
                                    if (!text.isEmpty()) link = base.resolve(text).toString();
                                } else if (rel == null || rel.isEmpty() || rel.equals("alternate")) {
                                    link = base.resolve(href.trim()).toString();
                                }
                            }
                            case "updated", "pubDate", "date" -> date = elementText(parser);
                            case "published" -> {
                                String published = elementText(parser);
                                if (date.isEmpty()) date = published;
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if (depth == 1) rootClosed = true;
                    if (depth == itemDepth) {
                        if (!date.trim().isEmpty() && (range == 0 || recent(date, now, range))) {
                            try {
                                String url = webAddress(link).toString();
                                String key = id.trim().isEmpty() ? url : id.trim();
                                if (items.size() < limit) items.putIfAbsent(key,
                                        new Item(key, title.trim().isEmpty() ? url : title.trim(), url, ""));
                            } catch (IOException unsafeItem) {
                                android.util.Log.w("SereneLiveFolders", "Skipped a feed item without a valid web address");
                            }
                        }
                        itemDepth = -1;
                    }
                    bases.remove(depth);
                }
            }
        } catch (XmlPullParserException | IllegalArgumentException invalid) {
            throw new IOException("Could not parse the RSS or Atom feed", invalid);
        }
        if (!rootClosed) throw new IOException("The feed is incomplete");
        if (!root.equals("feed") && !channel) throw new IOException("The feed has no channel");
        return new ArrayList<>(items.values());
    }

    private static String elementText(XmlPullParser parser) throws IOException, XmlPullParserException {
        int depth = parser.getDepth();
        StringBuilder text = new StringBuilder();
        for (int event = parser.nextToken(); event != XmlPullParser.END_DOCUMENT; event = parser.nextToken()) {
            if (event == XmlPullParser.DOCDECL) throw new IOException("Feed document types are not supported");
            if (event == XmlPullParser.END_TAG && parser.getDepth() == depth) return text.toString();
            if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT || event == XmlPullParser.ENTITY_REF) {
                if (parser.getText() != null) text.append(parser.getText());
            }
        }
        throw new IOException("The feed ended inside an item");
    }

    private static boolean recent(String value, long now, long range) {
        try {
            return Instant.parse(value.trim()).toEpochMilli() >= now - range;
        } catch (DateTimeParseException notIso) {
            try {
                return ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli() >= now - range;
            } catch (DateTimeParseException invalidDate) {
                return false;
            }
        }
    }

    static List<String> githubUrls(JSONObject state) throws IOException {
        String type = state.optString("type");
        if (!type.equals("issues") && !type.equals("pull-requests")) throw new IOException("Unsupported GitHub Live Folder type");
        JSONObject options = state.optJSONObject("options");
        if (options == null) options = new JSONObject();
        String query = (type.equals("issues") ? "is:issue" : "is:pr") + " is:open archived:false sort:updated-desc";
        if (type.equals("pull-requests") && !options.optBoolean("includeDrafts", true)) query += " draft:false";
        JSONArray excluded = options.optJSONArray("repoExcludes");
        for (int i = 0; excluded != null && i < excluded.length(); i++) {
            String repo = excluded.optString(i);
            if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) throw new IOException("Invalid GitHub repository filter");
            query += " -repo:" + repo;
        }
        String[] filters = {"author:@me", "assignee:@me", "user-review-requested:@me"};
        boolean[] enabled = {options.optBoolean("authorMe"), options.optBoolean("assignedMe", true),
                type.equals("pull-requests") && options.optBoolean("reviewRequested")};
        List<String> urls = new ArrayList<>();
        List<String> active = new ArrayList<>();
        for (int i = 0; i < filters.length; i++) {
            if (enabled[i]) active.add(filters[i]);
        }
        if (active.isEmpty()) throw new IOException("Enable at least one GitHub filter");
        if (type.equals("issues")) {
            urls.add("https://github.com/issues/assigned?q="
                    + URLEncoder.encode(query + " (" + String.join(" OR ", active) + ")", StandardCharsets.UTF_8.name()));
        } else for (String filter : active) {
            urls.add("https://github.com/pulls?q=" + URLEncoder.encode(query + " " + filter, StandardCharsets.UTF_8.name()));
        }
        return urls;
    }

    static List<Item> github(String body, boolean pulls) throws IOException {
        if (body.length() > MAX_BYTES) throw new IOException("GitHub response exceeds the 5 MB limit");
        Map<String, Item> items = new LinkedHashMap<>();
        if (body.trim().startsWith("{")) {
            try {
                if (!pulls) throw new IOException("GitHub returned an unrecognized issues response");
                JSONArray results = new JSONObject(body).getJSONObject("payload")
                        .getJSONObject("pullsDashboardSurfaceContentRoute").getJSONArray("results");
                for (int i = 0; i < results.length(); i++) {
                    JSONObject item = results.getJSONObject(i);
                    JSONObject author = item.optJSONObject("author");
                    addGithub(items, item.getString("permalink"), item.getString("title"),
                            author == null ? "" : author.optString("displayLogin"));
                }
                return new ArrayList<>(items.values());
            } catch (JSONException invalid) {
                throw new IOException("GitHub returned an unrecognized dashboard response", invalid);
            }
        }
        var document = Jsoup.parse(body, "https://github.com");
        if (document.selectFirst("input[name=login], form[action='/session']") != null)
            throw new IOException("Sign in to GitHub in this Space's Container, then refresh");
        String selector = pulls ? "a[id^=issue_][href*='/pull/']" : "a[data-testid=issue-listitem-title-link]";
        for (Element link : document.select(selector)) {
            Element row = link.closest(pulls ? "div[id^=issue_]" : "li");
            Element author = row == null ? null : row.selectFirst("[data-testid=author-filter-link], .opened-by a");
            addGithub(items, link.absUrl("href"), link.text(), author == null ? "" : author.text());
        }
        if (items.isEmpty() && document.selectFirst("[data-testid=issue-list], [data-testid=issue-list-container], "
                + "[data-testid=issue-list-empty-state], #issues_dashboard .blankslate, .js-issues-results .blankslate") == null)
            throw new IOException("GitHub's dashboard could not be read; open the source and retry");
        return new ArrayList<>(items.values());
    }

    private static void addGithub(Map<String, Item> items, String address, String title, String subtitle) throws IOException {
        URI url = webAddress(address);
        if (!"https".equals(url.getScheme()) || !"github.com".equals(url.getHost())
                || !url.getPath().matches("/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/(issues|pull)/[0-9]+"))
            throw new IOException("GitHub returned an invalid item address");
        String[] path = url.getPath().split("/");
        String id = path[1] + "/" + path[2] + "#" + path[4];
        if (items.size() < MAX_ITEMS) items.putIfAbsent(id, new Item(id, title, url.toString(), subtitle));
    }
}
