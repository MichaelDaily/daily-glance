package app.dailyglance;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;

/** Picks the profile: work during work hours on work days, home on holidays, PTO and everything else. */
final class Rules {

    /** Why the profile was chosen, for the status file. */
    static String reason = "";

    static Config.Profile pick(Config c, LocalDateTime now, List<Event> events) {
        if (c.forceProfile.equals("work")) { reason = "forced by config"; return c.work; }
        if (c.forceProfile.equals("home")) { reason = "forced by config"; return c.home; }
        LocalDate today = now.toLocalDate();
        if (!c.workDays.contains(today.getDayOfWeek().getValue())) { reason = "not a work day"; return c.home; }
        int m = now.getHour() * 60 + now.getMinute();
        if (m < c.workStart || m >= c.workEnd) { reason = "outside work hours"; return c.home; }
        String h = holiday(c, today);
        if (h != null) { reason = "holiday: " + h; return c.home; }
        if (c.datesOff.contains(today.toString())) { reason = "date off in config"; return c.home; }
        Event pto = pto(c, today, events);
        if (pto != null) { reason = "PTO on calendar: " + pto.title; return c.home; }
        reason = "work hours";
        return c.work;
    }

    static Event pto(Config c, LocalDate today, List<Event> events) {
        if (events == null) return null;
        for (Event e : events) {
            if (!e.coversDay(today)) continue;
            if (!c.ptoCalendars.isEmpty() && !containsIgnoreCase(c.ptoCalendars, e.calendar)) continue;
            String t = e.title.toLowerCase(Locale.US);
            for (String k : c.ptoKeywords) if (t.contains(k.toLowerCase(Locale.US))) return e;
        }
        return null;
    }

    static boolean containsIgnoreCase(List<String> list, String s) {
        for (String x : list) if (x.equalsIgnoreCase(s)) return true;
        return false;
    }

    /** The holiday's name if the day is one (US federal, observed on Friday or Monday), else null. */
    static String holiday(Config c, LocalDate d) {
        int y = d.getYear();
        if (c.usFederalHolidays) {
            if (observed(d, LocalDate.of(y, 1, 1)) || observed(d, LocalDate.of(y + 1, 1, 1))) return "New Year's Day";
            if (d.equals(nth(y, Month.JANUARY, DayOfWeek.MONDAY, 3))) return "Martin Luther King Jr. Day";
            if (d.equals(nth(y, Month.FEBRUARY, DayOfWeek.MONDAY, 3))) return "Presidents' Day";
            if (d.equals(LocalDate.of(y, 5, 31).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))) return "Memorial Day";
            if (observed(d, LocalDate.of(y, 6, 19))) return "Juneteenth";
            if (observed(d, LocalDate.of(y, 7, 4))) return "Independence Day";
            if (d.equals(nth(y, Month.SEPTEMBER, DayOfWeek.MONDAY, 1))) return "Labor Day";
            if (d.equals(nth(y, Month.OCTOBER, DayOfWeek.MONDAY, 2))) return "Columbus Day";
            if (observed(d, LocalDate.of(y, 11, 11))) return "Veterans Day";
            if (d.equals(thanksgiving(y))) return "Thanksgiving";
            if (observed(d, LocalDate.of(y, 12, 25))) return "Christmas Day";
        }
        for (String x : c.extraHolidays) {
            switch (x.toLowerCase(Locale.US)) {
                case "day_after_thanksgiving": if (d.equals(thanksgiving(y).plusDays(1))) return "Day after Thanksgiving"; break;
                case "christmas_eve": if (d.equals(LocalDate.of(y, 12, 24))) return "Christmas Eve"; break;
                case "new_years_eve": if (d.equals(LocalDate.of(y, 12, 31))) return "New Year's Eve"; break;
                default: break;
            }
        }
        return null;
    }

    private static LocalDate thanksgiving(int y) { return nth(y, Month.NOVEMBER, DayOfWeek.THURSDAY, 4); }

    private static LocalDate nth(int y, Month m, DayOfWeek dow, int n) {
        return LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, dow));
    }

    /** True when d is the holiday, or its weekday stand-in when it falls on a weekend. */
    private static boolean observed(LocalDate d, LocalDate holiday) {
        LocalDate obs = holiday;
        if (holiday.getDayOfWeek() == DayOfWeek.SATURDAY) obs = holiday.minusDays(1);
        else if (holiday.getDayOfWeek() == DayOfWeek.SUNDAY) obs = holiday.plusDays(1);
        return d.equals(obs);
    }
}
