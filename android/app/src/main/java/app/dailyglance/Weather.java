package app.dailyglance;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Current conditions, today and tomorrow, sunrise and sunset, from Open-Meteo (free, no key). */
final class Weather {
    int temp, code, codeTomorrow, hi, lo, hiTomorrow, loTomorrow, rain = -1, rainTomorrow = -1;
    boolean day = true;
    String sunrise = "", sunset = "";

    static Weather fetch(Config c) throws Exception {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code,is_day"
                        + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,sunrise,sunset"
                        + "&temperature_unit=%s&timezone=auto&forecast_days=2",
                c.latitude, c.longitude, c.fahrenheit ? "fahrenheit" : "celsius");
        JSONObject o = new JSONObject(Net.get(url));
        JSONObject cur = o.getJSONObject("current");
        JSONObject d = o.getJSONObject("daily");
        Weather w = new Weather();
        w.temp = (int) Math.round(cur.getDouble("temperature_2m"));
        w.code = cur.getInt("weather_code");
        w.day = cur.optInt("is_day", 1) == 1;
        JSONArray hi = d.getJSONArray("temperature_2m_max"), lo = d.getJSONArray("temperature_2m_min");
        JSONArray codes = d.getJSONArray("weather_code"), rain = d.optJSONArray("precipitation_probability_max");
        w.hi = (int) Math.round(hi.getDouble(0));
        w.lo = (int) Math.round(lo.getDouble(0));
        if (rain != null && !rain.isNull(0)) w.rain = rain.optInt(0, -1);
        if (hi.length() > 1) {
            w.hiTomorrow = (int) Math.round(hi.getDouble(1));
            w.loTomorrow = (int) Math.round(lo.getDouble(1));
            w.codeTomorrow = codes.getInt(1);
            if (rain != null && rain.length() > 1 && !rain.isNull(1)) w.rainTomorrow = rain.optInt(1, -1);
        }
        w.sunrise = clock(d.optJSONArray("sunrise"));
        w.sunset = clock(d.optJSONArray("sunset"));
        return w;
    }

    private static String clock(JSONArray a) {
        try {
            return LocalDateTime.parse(a.getString(0)).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US));
        } catch (Exception e) {
            return "";
        }
    }

    /** WMO weather codes as Open-Meteo documents them. */
    static String describe(int c) {
        switch (c) {
            case 0: return "Clear";
            case 1: return "Mostly clear";
            case 2: return "Partly cloudy";
            case 3: return "Cloudy";
            case 45: case 48: return "Fog";
            case 51: case 53: case 55: return "Drizzle";
            case 56: case 57: return "Freezing drizzle";
            case 61: case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: case 73: case 75: case 77: return "Snow";
            case 80: case 81: return "Showers";
            case 82: return "Heavy showers";
            case 85: case 86: return "Snow showers";
            case 95: return "Thunderstorms";
            case 96: case 99: return "Storms with hail";
            default: return "";
        }
    }
}
