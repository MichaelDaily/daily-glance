package app.dailyglance;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.xml.parsers.DocumentBuilderFactory;

import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Reads iCloud calendars over CalDAV with an Apple ID and an app-specific password. */
final class CalDav {

    static final String ROOT = "https://caldav.icloud.com/";
    private static final MediaType XML = MediaType.parse("application/xml; charset=utf-8");

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build();
    private final String auth;
    private String home;                                     // calendar-home-set, once found
    final Map<String, String> calendars = new LinkedHashMap<>(); // display name -> URL

    CalDav(String appleId, String appPassword) {
        auth = Credentials.basic(appleId, appPassword, StandardCharsets.UTF_8);
    }

    /** Finds the account's calendars once; later calls reuse them. */
    void discover() throws IOException {
        if (home != null && !calendars.isEmpty()) return;
        Document d = dav("PROPFIND", ROOT, "0",
                "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:current-user-principal/></d:prop></d:propfind>");
        String principal = hrefIn(d, "current-user-principal");
        if (principal == null) throw new IOException("iCloud did not name the account (check the Apple ID)");
        String principalUrl = resolve(ROOT, principal);
        d = dav("PROPFIND", principalUrl, "0",
                "<d:propfind xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\"><d:prop><c:calendar-home-set/></d:prop></d:propfind>");
        String h = hrefIn(d, "calendar-home-set");
        if (h == null) throw new IOException("iCloud did not give a calendar home");
        home = resolve(principalUrl, h);
        d = dav("PROPFIND", home, "1",
                "<d:propfind xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\"><d:prop>"
                        + "<d:displayname/><d:resourcetype/><c:supported-calendar-component-set/></d:prop></d:propfind>");
        calendars.clear();
        for (Element r : children(d.getDocumentElement(), "response")) {
            String href = text(first(r, "href"));
            Element type = first(r, "resourcetype");
            if (href == null || type == null || first(type, "calendar") == null) continue;
            Element comps = first(r, "supported-calendar-component-set");
            if (comps != null) {
                // Reminders lists are calendars too (VTODO only): keep the ones that hold events.
                NodeList cs = comps.getElementsByTagNameNS("*", "comp");
                boolean events = cs.getLength() == 0;
                for (int i = 0; i < cs.getLength(); i++)
                    if ("VEVENT".equalsIgnoreCase(((Element) cs.item(i)).getAttribute("name"))) events = true;
                if (!events) continue;
            }
            String name = text(first(r, "displayname"));
            if (name == null || name.isEmpty()) name = href;
            calendars.put(name.trim(), resolve(home, href));
        }
        if (calendars.isEmpty()) throw new IOException("no calendars found on this Apple ID");
    }

    /** Events in [from, to) from the named calendars (empty = all), each tagged with its calendar's name. */
    List<Event> events(List<String> names, ZonedDateTime from, ZonedDateTime to, ZoneId zone) throws IOException {
        discover();
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
        String s = from.withZoneSameInstant(ZoneOffset.UTC).format(f), e = to.withZoneSameInstant(ZoneOffset.UTC).format(f);
        String body = "<c:calendar-query xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\">"
                + "<d:prop><c:calendar-data><c:expand start=\"" + s + "\" end=\"" + e + "\"/></c:calendar-data></d:prop>"
                + "<c:filter><c:comp-filter name=\"VCALENDAR\"><c:comp-filter name=\"VEVENT\">"
                + "<c:time-range start=\"" + s + "\" end=\"" + e + "\"/></c:comp-filter></c:comp-filter></c:filter>"
                + "</c:calendar-query>";
        List<Event> out = new ArrayList<>();
        for (Map.Entry<String, String> cal : calendars.entrySet()) {
            if (!names.isEmpty() && !Rules.containsIgnoreCase(names, cal.getKey())) continue;
            Document d = dav("REPORT", cal.getValue(), "1", body);
            NodeList data = d.getElementsByTagNameNS("*", "calendar-data");
            for (int i = 0; i < data.getLength(); i++)
                out.addAll(ICal.parse(data.item(i).getTextContent(), cal.getKey(), from, to, zone));
        }
        return out;
    }

    Document dav(String method, String url, String depth, String body) throws IOException {
        for (int hop = 0; hop < 5; hop++) {
            Request req = new Request.Builder().url(url)
                    .header("Authorization", auth).header("Depth", depth)
                    .header("User-Agent", "DailyGlance/1.6 (Android TV)")
                    .method(method, RequestBody.create(XML, body)).build();
            try (Response r = http.newCall(req).execute()) {
                if (r.code() == 301 || r.code() == 302 || r.code() == 307 || r.code() == 308) {
                    String loc = r.header("Location");
                    if (loc == null) throw new IOException(method + " redirect without a location");
                    url = resolve(url, loc);
                    continue;
                }
                if (r.code() == 401) throw new IOException("iCloud refused the sign-in (check the Apple ID and app-specific password)");
                if (r.code() != 207 && r.code() != 200) throw new IOException(method + " answered HTTP " + r.code());
                byte[] bytes = r.body() == null ? new byte[0] : r.body().bytes();
                try {
                    DocumentBuilderFactory fac = DocumentBuilderFactory.newInstance();
                    fac.setNamespaceAware(true);
                    return fac.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
                } catch (Exception ex) {
                    throw new IOException("unreadable answer from iCloud: " + ex.getMessage());
                }
            }
        }
        throw new IOException("too many redirects from iCloud");
    }

    static String hrefIn(Document d, String prop) {
        NodeList n = d.getElementsByTagNameNS("*", prop);
        for (int i = 0; i < n.getLength(); i++) {
            Element href = first((Element) n.item(i), "href");
            if (href != null) return text(href);
        }
        return null;
    }

    static Element first(Element parent, String local) {
        NodeList n = parent.getElementsByTagNameNS("*", local);
        return n.getLength() == 0 ? null : (Element) n.item(0);
    }

    static List<Element> children(Element parent, String local) {
        List<Element> out = new ArrayList<>();
        for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling())
            if (c instanceof Element && local.equals(c.getLocalName())) out.add((Element) c);
        return out;
    }

    static String text(Element e) {
        return e == null ? null : e.getTextContent().trim();
    }

    static String resolve(String base, String ref) {
        HttpUrl b = HttpUrl.parse(base);
        HttpUrl r = b == null ? null : b.resolve(ref.trim());
        return r == null ? ref.trim() : r.toString();
    }
}
