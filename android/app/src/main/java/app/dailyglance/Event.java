package app.dailyglance;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** One calendar event occurrence, in the TV's time zone. */
final class Event implements Comparable<Event> {
    String calendar = "", title = "";
    ZonedDateTime start, end;
    boolean allDay, recurring;

    boolean coversDay(LocalDate day) {
        ZoneId z = start.getZone();
        ZonedDateTime dayStart = day.atStartOfDay(z), dayEnd = day.plusDays(1).atStartOfDay(z);
        return start.isBefore(dayEnd) && end.isAfter(dayStart);
    }

    @Override
    public int compareTo(Event o) {
        if (allDay != o.allDay && start.toLocalDate().equals(o.start.toLocalDate())) return allDay ? -1 : 1;
        return start.compareTo(o.start);
    }
}
