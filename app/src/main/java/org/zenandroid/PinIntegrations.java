package org.zenandroid;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class PinIntegrations {
    enum Provider {
        GITHUB("GitHub pull requests", "githubPinPreview", R.drawable.zen_picker_logo_github, "Status and checks"),
        GMAIL("Gmail", "gmailPinPreview", R.drawable.site_gmail, "Unread mail"),
        CALENDAR("Google Calendar", "calendarPinPreview", R.drawable.site_calendar, "Upcoming events"),
        NOTION("Notion", "notionPinPreview", R.drawable.ic_bookmark, "Recent pages"),
        FIGMA("Figma", "figmaPinPreview", R.drawable.ic_layout, "Recent files");

        final String label, pref, description;
        final int icon;

        Provider(String label, String pref, int icon, String description) {
            this.label = label;
            this.pref = pref;
            this.icon = icon;
            this.description = description;
        }
    }

    private static final Pattern SLOT = Pattern.compile("[0-9]{1,3}");
    private static final Pattern GOOGLE_ACCOUNT = Pattern.compile("^/(?:mail|calendar)/u/([^/]+)(?:/|$)");
    private static final Pattern NOTION_ID = Pattern.compile("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern ITEM_ID = Pattern.compile("[A-Za-z0-9_-]{1,200}");
    private static final int MAX_ITEMS = 5;
    private static final Pattern GITHUB_PR =
            Pattern.compile("/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/pull/([1-9][0-9]{0,9})(?:/(?:checks|commits|files|changes))?/?");
    private static final String ORIGIN = "https://github.com";

    record GitHubPull(String repository, String number) {
        String label() { return repository + " #" + number; }
        String checksUrl() { return ORIGIN + "/" + repository + "/pull/" + number + "/checks"; }
    }

    record Preview(String title, String status, String checks) {}
    record Link(String title, String detail, String url) {}
    record Panel(String summary, List<Link> items, Link action) {}
    record Target(Provider provider, String page, String resource, GitHubPull pull) {
        String title() { return pull != null ? pull.label() : provider.label; }
        String openLabel() { return pull != null ? "Open pull request" : "Open pinned tab"; }
    }

    private PinIntegrations() {}

    static Target match(String address) {
        final URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getPort() != -1) return null;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return switch (host) {
            case "github.com" -> github(uri);
            case "mail.google.com", "calendar.google.com" -> google(uri, host);
            case "app.notion.com", "www.notion.so", "notion.so" ->
                    new Target(Provider.NOTION, "https://app.notion.com/", "https://app.notion.com/api/v3/", null);
            case "figma.com", "www.figma.com" ->
                    new Target(Provider.FIGMA, "https://www.figma.com/", "https://www.figma.com/api/recent_files", null);
            default -> null;
        };
    }

    private static Target github(URI uri) {
        var path = GITHUB_PR.matcher(uri.getRawPath());
        if (!path.matches()) return null;
        for (String part : path.group(1).split("/")) if (List.of(".", "..").contains(part)) return null;
        var pull = new GitHubPull(path.group(1), path.group(2));
        return new Target(Provider.GITHUB, ORIGIN + "/", pull.checksUrl(), pull);
    }

    private static Target google(URI uri, String host) {
        String slot = null;
        var account = GOOGLE_ACCOUNT.matcher(uri.getPath());
        if (account.find()) slot = account.group(1);
        String query = uri.getRawQuery();
        if (query != null) for (String pair : query.split("&")) {
            String[] entry = pair.split("=", 2);
            if (!android.net.Uri.decode(entry[0]).equals("authuser")) continue;
            String value = entry.length == 2 ? android.net.Uri.decode(entry[1]) : "";
            if (slot != null && !slot.equals(value)) return null;
            slot = value;
        }
        if (slot == null) slot = "0";
        if (!SLOT.matcher(slot).matches()) return null;
        if (host.equals("mail.google.com")) {
            String base = "https://mail.google.com/mail/u/" + slot + "/";
            return new Target(Provider.GMAIL, base, base + "feed/atom/%5Esq_ig_i_personal", null);
        }
        String page = "https://calendar.google.com/calendar/u/" + slot + "/r/agenda";
        return new Target(Provider.CALENDAR, page, page, null);
    }

    static Panel panel(Target target, String body) throws JSONException {
        return switch (target.provider()) {
            case GITHUB -> {
                var pr = parse(target.pull(), body);
                yield new Panel(pr.title() + "\n\n" + pr.status() + " · " + pr.checks(), List.of(), null);
            }
            case GMAIL -> gmail(target, body);
            case FIGMA, NOTION -> recent(target, body);
            case CALENDAR -> calendar(target, body);
        };
    }

    private static Panel gmail(Target target, String body) throws JSONException {
        var doc = Jsoup.parse(body, "", org.jsoup.parser.Parser.xmlParser());
        Element feed = doc.selectFirst("*|feed");
        if (feed == null || feed.selectFirst("*|fullcount") == null)
            throw new JSONException("Missing Gmail feed");
        String count = feed.selectFirst("*|fullcount").text();
        if (!count.matches("[0-9]{1,10}")) throw new JSONException("Invalid unread count");
        List<Link> messages = new ArrayList<>();
        for (Element entry : feed.select("*|entry")) {
            Element link = entry.selectFirst("*|link");
            String id = "";
            if (link != null) {
                var match = Pattern.compile("[?&]message_id=([A-Za-z0-9_-]{1,200})(?:&|$)").matcher(link.attr("href"));
                if (match.find()) id = match.group(1);
            }
            Element title = entry.selectFirst("*|title");
            Element sender = entry.selectFirst("*|author > *|name");
            messages.add(new Link(title == null || title.text().isBlank() ? "(No subject)" : title.text(),
                    sender == null ? "" : sender.text(), target.page() + "#inbox" + (id.isEmpty() ? "" : "/" + id)));
            if (messages.size() == MAX_ITEMS) break;
        }
        return new Panel(count + ("1".equals(count) ? " unread message" : " unread messages"), messages,
                new Link("Compose", "", target.page() + "#inbox?compose=new"));
    }

    private record Recent(Link link, long time) {}

    private static Panel recent(Target target, String body) throws JSONException {
        boolean notion = target.provider() == Provider.NOTION;
        JSONObject data = new JSONObject(body);
        JSONArray items = notion ? data.getJSONArray("pages") : data.getJSONObject("meta").getJSONArray("recent_files");
        List<Recent> ordered = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            String id = item.optString(notion ? "id" : "key");
            if (!(notion ? NOTION_ID : ITEM_ID).matcher(id).matches()) continue;
            long time = notion ? item.optLong("visitedAt") : figmaTime(item);
            String title = item.optString("name");
            String url = target.page() + (notion ? "p/" + id.replace("-", "") : "file/" + id);
            ordered.add(new Recent(new Link(title.isBlank() ? "Untitled" : title, "", url), time));
        }
        ordered.sort(Comparator.comparingLong(Recent::time).reversed());
        boolean empty = ordered.isEmpty();
        return new Panel(notion ? (empty ? "No recent pages" : "Recent pages") : (empty ? "No recent files" : "Recent files"),
                ordered.stream().limit(MAX_ITEMS).map(Recent::link).toList(), null);
    }

    private static long figmaTime(JSONObject item) throws JSONException {
        String stamp = item.optString("touched_at", item.optString("updated_at"));
        if (stamp.isBlank()) return 0;
        try {
            return java.time.Instant.parse(stamp).toEpochMilli();
        } catch (java.time.format.DateTimeParseException invalid) {
            throw new JSONException("Invalid Figma file date");
        }
    }

    private static Panel calendar(Target target, String body) throws JSONException {
        JSONArray events = new JSONArray(body);
        if (events.length() == 0) return new Panel("No upcoming events", List.of(), null);
        List<Link> links = new ArrayList<>();
        for (int i = 0; i < events.length() && links.size() < MAX_ITEMS; i++) {
            JSONObject event = events.getJSONObject(i);
            String id = event.getString("id"), title = event.getString("title");
            if (title.isBlank() || !ITEM_ID.matcher(id).matches()) continue;
            String url = target.page().substring(0, target.page().lastIndexOf('/') + 1) + "eventedit/" + id;
            links.add(new Link(title, event.optString("detail"), url));
        }
        if (links.isEmpty()) throw new JSONException("No readable Calendar events");
        return new Panel("Upcoming events", links, null);
    }

    static Preview parse(GitHubPull pull, String html) throws JSONException {
        for (Element script : Jsoup.parse(html).select("script[type=application/json][data-target=react-app.embeddedData]")) {
            JSONObject payload = new JSONObject(script.data()).optJSONObject("payload");
            if (payload == null) continue;
            JSONObject layout = payload.optJSONObject("pullRequestsLayoutRoute");
            if (layout == null) continue;
            JSONObject data = layout.getJSONObject("pullRequest");
            if (!pull.number().equals(data.getString("number"))) throw new JSONException("Unexpected pull request");
            String title = data.getString("title");
            if (title.isBlank()) throw new JSONException("Missing pull request title");
            String status = !data.isNull("mergedTime") ? "Merged" : switch (data.getString("state")) {
                case "OPEN" -> "Open";
                case "CLOSED" -> "Closed";
                case "MERGED" -> "Merged";
                case "DRAFT" -> "Draft";
                default -> throw new JSONException("Unrecognized pull request state");
            };
            JSONObject route = payload.optJSONObject("pullRequestsChecksRoute.Main");
            String checks = "Check status unavailable";
            if (route != null) {
                var content = Jsoup.parseBodyFragment(route.getString("value"));
                Element marker = content.selectFirst("[data-favicon-override]");
                if (marker != null) {
                    String icon = marker.attr("data-favicon-override");
                    if (icon.endsWith("/favicon-success.svg")) checks = "Checks passed";
                    else if (icon.endsWith("/favicon-failure.svg")) checks = "Checks need attention";
                    else if (icon.endsWith("/favicon-pending.svg")) checks = "Checks pending";
                } else if (content.selectFirst("a[href*=automating-your-workflow-with-github-actions]") != null
                        || content.text().contains("No checks")) {
                    checks = "No checks reported";
                }
            }
            return new Preview(title, status, checks);
        }
        throw new JSONException("Missing GitHub pull request data");
    }
}
