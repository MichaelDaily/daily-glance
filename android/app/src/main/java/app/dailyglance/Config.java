package app.dailyglance;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Settings read from files/config.json on the TV. Every key has a default, so a missing file still runs. */
final class Config {

    static final class Profile {
        String name;
        String photos;            // sub-folder of files/photos
        boolean art;
        int artPerPhoto;          // with both art and photos: this many art slides, then one photo
        List<String> calendars = new ArrayList<>();   // calendar names to show; empty = all
        List<String> busyCalendars = new ArrayList<>(); // shown too, but every title replaced by busyLabel
        String busyLabel = "Personal";
        boolean weather = true, events = true, reminders = true;
    }

    String place = "New York";
    double latitude = 40.7128, longitude = -74.0060;
    boolean fahrenheit = true;
    String appleId = "", appPassword = "";
    int slideSeconds = 30;

    List<Integer> workDays = List.of(1, 2, 3, 4, 5);   // 1 = Monday ... 7 = Sunday
    int workStart = 8 * 60, workEnd = 17 * 60;          // minutes after midnight
    boolean usFederalHolidays = true;
    List<String> extraHolidays = new ArrayList<>();     // day_after_thanksgiving, christmas_eve, new_years_eve
    List<String> datesOff = new ArrayList<>();          // yyyy-MM-dd
    List<String> ptoCalendars = new ArrayList<>();      // empty = all calendars
    List<String> ptoKeywords = new ArrayList<>(List.of("PTO", "Vacation", "Out of Office", "OOO", "Day Off"));
    String forceProfile = "";                           // "work" or "home" to test one profile

    // Which museum art to show (Art Institute of Chicago styles, as the museum names them).
    List<String> artStyles = new ArrayList<>(List.of("Cubism", "Pop Art", "Surrealism", "Abstract Expressionism",
            "Abstraction", "Modernism", "Bauhaus", "Expressionism", "Post-Impressionism"));
    int artYearFrom = 1880;
    boolean artCopyrighted = true;   // modern works under copyright come at 843 px wide, personal viewing only

    // "Coming up": holidays, plus all-day events on these calendars (Home profile only), this many days ahead.
    List<String> countdownCalendars = new ArrayList<>(List.of("Family"));
    int countdownDays = 60;
    boolean birthdays = true;
    String birthdayGroup = "";   // a Contacts group name; empty = everyone with a birthday

    Profile work = new Profile(), home = new Profile();
    String error = null;

    Config() {
        work.name = "work"; work.photos = "work"; work.art = false; work.artPerPhoto = 2;
        home.name = "home"; home.photos = "family"; home.art = false; home.artPerPhoto = 2;
    }

    static Config load(File file) {
        Config c = new Config();
        if (!file.exists()) return c;
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            JSONObject loc = o.optJSONObject("location");
            if (loc != null) {
                c.place = loc.optString("name", c.place);
                c.latitude = loc.optDouble("latitude", c.latitude);
                c.longitude = loc.optDouble("longitude", c.longitude);
            }
            c.fahrenheit = !"celsius".equalsIgnoreCase(o.optString("units", "fahrenheit"));
            JSONObject ic = o.optJSONObject("icloud");
            if (ic != null) {
                c.appleId = ic.optString("apple_id", "").trim();
                c.appPassword = ic.optString("app_password", "").trim();
            }
            c.slideSeconds = Math.max(5, o.optInt("slide_seconds", c.slideSeconds));
            JSONObject r = o.optJSONObject("rules");
            if (r != null) {
                if (r.has("work_days")) c.workDays = ints(r.optJSONArray("work_days"));
                c.workStart = minutes(r.optString("work_start", ""), c.workStart);
                c.workEnd = minutes(r.optString("work_end", ""), c.workEnd);
                c.usFederalHolidays = r.optBoolean("us_federal_holidays", true);
                if (r.has("extra_holidays")) c.extraHolidays = strings(r.optJSONArray("extra_holidays"));
                if (r.has("dates_off")) c.datesOff = strings(r.optJSONArray("dates_off"));
                if (r.has("pto_calendars")) c.ptoCalendars = strings(r.optJSONArray("pto_calendars"));
                if (r.has("pto_keywords")) c.ptoKeywords = strings(r.optJSONArray("pto_keywords"));
                c.forceProfile = r.optString("force_profile", "").trim().toLowerCase();
            }
            JSONObject art = o.optJSONObject("art");
            if (art != null) {
                if (art.has("styles")) c.artStyles = strings(art.optJSONArray("styles"));
                c.artYearFrom = art.optInt("year_from", c.artYearFrom);
                c.artCopyrighted = art.optBoolean("include_copyrighted", c.artCopyrighted);
            }
            JSONObject cd = o.optJSONObject("countdowns");
            if (cd != null) {
                if (cd.has("calendars")) c.countdownCalendars = strings(cd.optJSONArray("calendars"));
                c.countdownDays = Math.max(7, Math.min(180, cd.optInt("days", c.countdownDays)));
                c.birthdays = cd.optBoolean("birthdays", c.birthdays);
                c.birthdayGroup = cd.optString("birthday_group", c.birthdayGroup).trim();
            }
            JSONObject p = o.optJSONObject("profiles");
            if (p != null) {
                profile(p.optJSONObject("work"), c.work);
                profile(p.optJSONObject("home"), c.home);
            }
        } catch (Exception e) {
            c.error = "config.json could not be read: " + e.getMessage();
        }
        return c;
    }

    private static void profile(JSONObject o, Profile p) {
        if (o == null) return;
        p.photos = o.optString("photos", p.photos);
        p.art = o.optBoolean("art", p.art);
        p.artPerPhoto = Math.max(1, o.optInt("art_per_photo", p.artPerPhoto));
        if (o.has("calendars")) p.calendars = strings(o.optJSONArray("calendars"));
        if (o.has("busy_calendars")) p.busyCalendars = strings(o.optJSONArray("busy_calendars"));
        p.busyLabel = o.optString("busy_label", p.busyLabel);
        p.weather = o.optBoolean("show_weather", p.weather);
        p.events = o.optBoolean("show_events", p.events);
        p.reminders = o.optBoolean("show_reminders", p.reminders);
    }

    private static int minutes(String hhmm, int fallback) {
        try {
            String[] s = hhmm.split(":");
            return Integer.parseInt(s[0].trim()) * 60 + Integer.parseInt(s[1].trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "").trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static List<Integer> ints(JSONArray a) {
        List<Integer> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optInt(i));
        return out;
    }
}
