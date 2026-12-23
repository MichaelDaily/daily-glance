package app.dailyglance;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads VEVENTs from iCalendar text and returns the occurrences inside a window. The server is asked to
 * expand repeating events; when it sends the rule instead, the common RRULE forms are expanded here.
 */
final class ICal {

    private static final class Raw {
        String uid = "", summary = "", rrule = null, status = "";
        ZonedDateTime start, end, recurrenceId;
        boolean allDay;
        Duration duration;
        List<ZonedDateTime> exdates = new ArrayList<>();
    }

    static List<Event> parse(String text, String calendar, ZonedDateTime from, ZonedDateTime to, ZoneId zone) {
        List<Raw> raws = new ArrayList<>();
        Raw cur = null;
        int depth = 0; // nested components inside a VEVENT (VALARM) are skipped
        for (String line : unfold(text)) {
            if (line.equals("BEGIN:VEVENT")) { cur = new Raw(); depth = 0; continue; }
            if (cur == null) continue;
            if (line.startsWith("BEGIN:")) { depth++; continue; }
            if (line.startsWith("END:") && depth > 0) { depth--; continue; }
            if (depth > 0) continue;
            if (line.equals("END:VEVENT")) { raws.add(cur); cur = null; continue; }
            int colon = colon(line);
            if (colon < 0) continue;
            String head = line.substring(0, colon), value = line.substring(colon + 1);
            String name = head.split(";", 2)[0].toUpperCase(Locale.US);
            switch (name) {
                case "UID": cur.uid = value; break;
                case "SUMMARY": cur.summary = unescape(value); break;
                case "STATUS": cur.status = value; break;
                case "RRULE": cur.rrule = value; break;
                case "DTSTART":
                    cur.allDay = head.toUpperCase(Locale.US).contains("VALUE=DATE") && !value.contains("T");
                    cur.start = time(head, value, zone);
                    break;
                case "DTEND": cur.end = time(head, value, zone); break;
                case "DURATION": cur.duration = duration(value); break;
                case "RECURRENCE-ID": cur.recurrenceId = time(head, value, zone); break;
                case "EXDATE":
                    for (String v : value.split(",")) { ZonedDateTime t = time(head, v, zone); if (t != null) cur.exdates.add(t); }
                    break;
                default: break;
            }
        }
        // Changed or moved instances of a repeating event replace the rule's occurrence at that time.
        Map<String, Set<Long>> overridden = new HashMap<>();
        for (Raw r : raws) if (r.recurrenceId != null)
            overridden.computeIfAbsent(r.uid, k -> new HashSet<>()).add(r.recurrenceId.toEpochSecond());

        List<Event> out = new ArrayList<>();
        for (Raw r : raws) {
            if (r.start == null || "CANCELLED".equalsIgnoreCase(r.status)) continue;
            Duration len;
            if (r.end != null) len = Duration.between(r.start, r.end);
            else if (r.duration != null) len = r.duration;
            else len = r.allDay ? Duration.ofDays(1) : Duration.ZERO;
            if (len.isNegative()) len = Duration.ZERO;
            List<ZonedDateTime> starts = new ArrayList<>();
            if (r.rrule != null && r.recurrenceId == null) {
                Set<Long> skip = new HashSet<>();
                for (ZonedDateTime x : r.exdates) skip.add(x.toEpochSecond());
                Set<Long> over = overridden.get(r.uid);
                if (over != null) skip.addAll(over);
                for (ZonedDateTime s : expand(r.start, r.rrule, from.minus(len), to))
                    if (!skip.contains(s.toEpochSecond())) starts.add(s);
            } else {
                starts.add(r.start);
            }
            for (ZonedDateTime s : starts) {
                ZonedDateTime e = s.plus(len);
                if (e.equals(s)) e = s.plusMinutes(1);
                if (!s.isBefore(to) || !e.isAfter(from)) continue;
                Event ev = new Event();
                ev.calendar = calendar;
                ev.title = r.summary.isEmpty() ? "(No title)" : r.summary;
                ev.allDay = r.allDay;
                ev.recurring = r.rrule != null || r.recurrenceId != null;
                ev.start = s.withZoneSameInstant(zone);
                ev.end = e.withZoneSameInstant(zone);
                out.add(ev);
            }
        }
        return out;
    }

    /** Occurrences of a repeating event that start before {@code to} and could still be running at {@code from}. */
    static List<ZonedDateTime> expand(ZonedDateTime dtstart, String rrule, ZonedDateTime from, ZonedDateTime to) {
        Map<String, String> p = new HashMap<>();
        for (String part : rrule.split(";")) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2) p.put(kv[0].toUpperCase(Locale.US), kv[1]);
        }
        String freq = p.getOrDefault("FREQ", "");
        int interval = parseInt(p.get("INTERVAL"), 1);
        int count = parseInt(p.get("COUNT"), Integer.MAX_VALUE);
        ZonedDateTime until = p.containsKey("UNTIL") ? time("", p.get("UNTIL"), dtstart.getZone()) : null;
        List<String> byDay = p.containsKey("BYDAY") ? List.of(p.get("BYDAY").split(",")) : List.of();
        List<Integer> byMonthDay = new ArrayList<>();
        if (p.containsKey("BYMONTHDAY")) for (String s : p.get("BYMONTHDAY").split(",")) byMonthDay.add(parseInt(s, 0));

        List<ZonedDateTime> out = new ArrayList<>();
        int made = 0;
        ZonedDateTime period = dtstart;
        for (int guard = 0; guard < 5000 && made < count; guard++) {
            List<ZonedDateTime> inPeriod = new ArrayList<>();
            switch (freq) {
                case "DAILY": inPeriod.add(period); break;
                case "WEEKLY":
                    if (byDay.isEmpty()) inPeriod.add(period);
                    else {
                        ZonedDateTime monday = period.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                        for (String d : byDay) {
                            DayOfWeek dow = dow(d);
                            if (dow != null) inPeriod.add(monday.plusDays(dow.getValue() - 1));
                        }
                    }
                    break;
                case "MONTHLY":
                    if (!byDay.isEmpty()) {
                        for (String d : byDay) {
                            ZonedDateTime x = nthInMonth(period, d);
                            if (x != null) inPeriod.add(x);
                        }
                    } else if (!byMonthDay.isEmpty()) {
                        for (int md : byMonthDay) {
                            int len = period.toLocalDate().lengthOfMonth();
                            int day = md > 0 ? md : len + md + 1;
                            if (day >= 1 && day <= len) inPeriod.add(period.withDayOfMonth(day));
                        }
                    } else if (dtstart.getDayOfMonth() <= period.toLocalDate().lengthOfMonth()) {
                        inPeriod.add(period.withDayOfMonth(dtstart.getDayOfMonth()));
                    }
                    break;
                case "YEARLY":
                    if (!(dtstart.getMonthValue() == 2 && dtstart.getDayOfMonth() == 29) || period.toLocalDate().isLeapYear())
                        inPeriod.add(period.withMonth(dtstart.getMonthValue()).withDayOfMonth(dtstart.getDayOfMonth()));
                    break;
                default:
                    out.add(dtstart);
                    return out;
            }
            inPeriod.sort(null);
            for (ZonedDateTime s : inPeriod) {
                if (s.isBefore(dtstart)) continue;
                if (until != null && s.isAfter(until)) return out;
                if (made >= count) return out;
                made++;
                if (!s.isBefore(to)) return out;
                if (!s.isBefore(from)) out.add(s);
            }
            switch (freq) {
                case "DAILY": period = period.plusDays(interval); break;
                case "WEEKLY": period = period.plusWeeks(interval); break;
                case "MONTHLY": period = dtstart.plusMonths((long) (guard + 1) * interval).withDayOfMonth(1).with(dtstart.toLocalTime()); break;
                case "YEARLY": period = period.plusYears(interval); break;
                default: return out;
            }
            // Jump close to the window instead of walking years of daily occurrences.
            if (freq.equals("DAILY") && count == Integer.MAX_VALUE && period.isBefore(from.minusDays(interval))) {
                long days = ChronoUnit.DAYS.between(period, from) / interval * interval;
                if (days > 0) period = period.plusDays(days);
            }
            if (period.isAfter(to.plusDays(1)) && !freq.equals("WEEKLY")) break;
            if (freq.equals("WEEKLY") && period.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).isAfter(to)) break;
        }
        return out;
    }

    private static ZonedDateTime nthInMonth(ZonedDateTime month, String byday) {
        String code = byday.replaceAll("[^A-Za-z]", "");
        String num = byday.replaceAll("[A-Za-z]", "");
        DayOfWeek dow = dow(code);
        if (dow == null) return null;
        int n = num.isEmpty() ? 1 : parseInt(num.replace("+", ""), 1);
        LocalDate first = month.toLocalDate().withDayOfMonth(1);
        LocalDate d = n > 0 ? first.with(TemporalAdjusters.dayOfWeekInMonth(n, dow))
                : first.with(TemporalAdjusters.lastInMonth(dow)).minusWeeks(-n - 1);
        if (d.getMonthValue() != first.getMonthValue()) return null;
        return month.with(d);
    }

    private static DayOfWeek dow(String code) {
        switch (code.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.US)) {
            case "MO": return DayOfWeek.MONDAY;
            case "TU": return DayOfWeek.TUESDAY;
            case "WE": return DayOfWeek.WEDNESDAY;
            case "TH": return DayOfWeek.THURSDAY;
            case "FR": return DayOfWeek.FRIDAY;
            case "SA": return DayOfWeek.SATURDAY;
            case "SU": return DayOfWeek.SUNDAY;
            default: return null;
        }
    }

    /** DTSTART-style value: 20261224, 20261224T090000, 20261224T140000Z, with an optional TZID parameter. */
    static ZonedDateTime time(String head, String value, ZoneId fallback) {
        try {
            value = value.trim();
            if (value.length() == 8) return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(fallback);
            boolean utc = value.endsWith("Z");
            LocalDateTime t = LocalDateTime.parse(value.replace("Z", ""), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"));
            if (utc) return t.atZone(ZoneOffset.UTC);
            ZoneId z = fallback;
            for (String param : head.split(";")) {
                if (param.toUpperCase(Locale.US).startsWith("TZID=")) {
                    try { z = ZoneId.of(param.substring(5).replace("\"", "")); } catch (Exception ignored) { }
                }
            }
            return t.atZone(z);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> unfold(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = null;
        for (String l : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            if ((l.startsWith(" ") || l.startsWith("\t")) && cur != null) cur.append(l.substring(1));
            else {
                if (cur != null) out.add(cur.toString());
                cur = new StringBuilder(l);
            }
        }
        if (cur != null) out.add(cur.toString());
        return out;
    }

    /** The colon that ends the property name and parameters (one inside a quoted parameter does not count). */
    private static int colon(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ':' && !quoted) return i;
        }
        return -1;
    }

    private static String unescape(String s) {
        return s.replace("\\n", " ").replace("\\N", " ").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim();
    }

    /** iCalendar durations: P1D, PT1H30M, P1DT2H, P2W. */
    private static Duration duration(String v) {
        try {
            v = v.trim().replace("+", "");
            if (v.endsWith("W")) return Duration.ofDays(7L * Integer.parseInt(v.replaceAll("[^0-9]", "")));
            return Duration.parse(v);
        } catch (Exception e) {
            return null;
        }
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }
}
