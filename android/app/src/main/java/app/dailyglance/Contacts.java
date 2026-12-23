package app.dailyglance;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Birthdays from iCloud Contacts over CardDAV, with the same Apple ID and app-specific password as the calendar.
 * Only the name and birthday of each card are kept; nothing else is stored.
 */
final class Contacts {
    static final String ROOT = "https://contacts.icloud.com/";

    static final class Birthday {
        String name;
        MonthDay day;
        int year;   // 0 when the card has no year
    }

    private final CalDav dav;
    private final List<String> books = new ArrayList<>();

    Contacts(CalDav transport) {
        dav = transport;
    }

    private void discover() throws IOException {
        if (!books.isEmpty()) return;
        Document d = dav.dav("PROPFIND", ROOT, "0",
                "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:current-user-principal/></d:prop></d:propfind>");
        String principal = CalDav.hrefIn(d, "current-user-principal");
        if (principal == null) throw new IOException("iCloud Contacts did not name the account");
        String pu = CalDav.resolve(ROOT, principal);
        d = dav.dav("PROPFIND", pu, "0",
                "<d:propfind xmlns:d=\"DAV:\" xmlns:a=\"urn:ietf:params:xml:ns:carddav\"><d:prop><a:addressbook-home-set/></d:prop></d:propfind>");
        String h = CalDav.hrefIn(d, "addressbook-home-set");
        if (h == null) throw new IOException("iCloud Contacts did not give an address book");
        String home = CalDav.resolve(pu, h);
        d = dav.dav("PROPFIND", home, "1",
                "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>");
        for (Element r : CalDav.children(d.getDocumentElement(), "response")) {
            String href = CalDav.text(CalDav.first(r, "href"));
            Element type = CalDav.first(r, "resourcetype");
            if (href != null && type != null && CalDav.first(type, "addressbook") != null) books.add(CalDav.resolve(home, href));
        }
        if (books.isEmpty()) throw new IOException("no address book found");
    }

    /** Everyone with a birthday; with a group name, only that group's members. */
    List<Birthday> birthdays(String group) throws IOException {
        discover();
        String body = "<a:addressbook-query xmlns:d=\"DAV:\" xmlns:a=\"urn:ietf:params:xml:ns:carddav\">"
                + "<d:prop><a:address-data/></d:prop>"
                + (group.isEmpty() ? "<a:filter><a:prop-filter name=\"BDAY\"/></a:filter>" : "")
                + "</a:addressbook-query>";
        List<Birthday> out = new ArrayList<>();
        Map<String, Birthday> byUid = new HashMap<>();
        Set<String> members = null;
        for (String book : books) {
            Document d = dav.dav("REPORT", book, "1", body);
            NodeList cards = d.getElementsByTagNameNS("*", "address-data");
            for (int i = 0; i < cards.getLength(); i++) {
                Map<String, List<String>> v = parse(cards.item(i).getTextContent());
                boolean isGroup = "group".equalsIgnoreCase(one(v, "X-ADDRESSBOOKSERVER-KIND"));
                if (isGroup) {
                    if (!group.isEmpty() && group.equalsIgnoreCase(one(v, "FN"))) {
                        members = new HashSet<>();
                        for (String m : v.getOrDefault("X-ADDRESSBOOKSERVER-MEMBER", List.of()))
                            members.add(m.replaceFirst("(?i)^urn:uuid:", ""));
                    }
                    continue;
                }
                Birthday b = birthday(one(v, "BDAY"));
                if (b == null) continue;
                b.name = name(v);
                if (b.name.isEmpty()) continue;
                out.add(b);
                byUid.put(one(v, "UID"), b);
            }
        }
        if (group.isEmpty()) return out;
        if (members == null) throw new IOException("no contact group named \"" + group + "\"");
        List<Birthday> picked = new ArrayList<>();
        for (Map.Entry<String, Birthday> e : byUid.entrySet()) if (members.contains(e.getKey())) picked.add(e.getValue());
        return picked;
    }

    private static String name(Map<String, List<String>> v) {
        String nick = one(v, "NICKNAME");
        if (!nick.isEmpty()) return nick;
        String n = one(v, "N");
        if (!n.isEmpty()) {
            String[] parts = n.split(";", -1);
            if (parts.length > 1 && !parts[1].isEmpty()) return parts[1];   // first name is friendlier on a wall
        }
        return one(v, "FN");
    }

    static Birthday birthday(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String s = raw.trim();
        int t = s.indexOf('T');
        if (t > 0) s = s.substring(0, t);
        s = s.replace("-", "");
        Birthday b = new Birthday();
        try {
            if (s.length() == 8) {
                int y = Integer.parseInt(s.substring(0, 4));
                b.day = MonthDay.of(Integer.parseInt(s.substring(4, 6)), Integer.parseInt(s.substring(6, 8)));
                b.year = y <= 1604 ? 0 : y;   // Apple writes 1604 for "no year"
            } else if (s.length() == 4) {      // --MMDD
                b.day = MonthDay.of(Integer.parseInt(s.substring(0, 2)), Integer.parseInt(s.substring(2, 4)));
            } else return null;
        } catch (Exception e) {
            return null;
        }
        return b;
    }

    /** Property name (no parameters) -> values, from one vCard. */
    private static Map<String, List<String>> parse(String card) {
        Map<String, List<String>> m = new HashMap<>();
        String[] raw = card.replace("\r\n", "\n").split("\n");
        List<String> lines = new ArrayList<>();
        for (String l : raw) {
            if ((l.startsWith(" ") || l.startsWith("\t")) && !lines.isEmpty())
                lines.set(lines.size() - 1, lines.get(lines.size() - 1) + l.substring(1));
            else lines.add(l);
        }
        for (String l : lines) {
            int c = l.indexOf(':');
            if (c <= 0) continue;
            String head = l.substring(0, c);
            int dot = head.indexOf('.'), semi = head.indexOf(';');   // "item1.BDAY" style prefixes
            if (dot >= 0 && (semi < 0 || dot < semi)) head = head.substring(dot + 1);
            String key = head.split(";", 2)[0].toUpperCase(Locale.US);
            m.computeIfAbsent(key, k -> new ArrayList<>()).add(l.substring(c + 1).replace("\\,", ",").replace("\\;", ";").trim());
        }
        return m;
    }

    private static String one(Map<String, List<String>> v, String k) {
        List<String> l = v.get(k);
        return l == null || l.isEmpty() ? "" : l.get(0);
    }

    static int ageOn(Birthday b, LocalDate day) {
        return b.year == 0 ? 0 : day.getYear() - b.year;
    }
}
