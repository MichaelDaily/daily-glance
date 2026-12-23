package app.dailyglance;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.media.ExifInterface;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * "June 2024 · Pinehurst, North Carolina" for a photo, from the date and GPS position the camera wrote into it.
 * Places are looked up once with the TV's geocoder and remembered in files/places.json.
 */
final class Memory {
    private final Context ctx;
    private final File cacheFile;
    private JSONObject cache;

    Memory(Context c, File files) {
        ctx = c;
        cacheFile = new File(files, "places.json");
    }

    String describe(File photo) {
        try {
            ExifInterface x = new ExifInterface(photo.getPath());
            String when = "";
            String raw = x.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            if (raw == null) raw = x.getAttribute(ExifInterface.TAG_DATETIME);
            if (raw != null && raw.length() >= 10) {
                LocalDate d = LocalDateTime.parse(raw.trim().substring(0, 19), DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")).toLocalDate();
                LocalDate today = LocalDate.now();
                int years = today.getYear() - d.getYear();
                if (years > 0 && d.getMonthValue() == today.getMonthValue() && d.getDayOfMonth() == today.getDayOfMonth())
                    when = years == 1 ? "One year ago today" : years + " years ago today";
                else
                    when = d.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US));
            }
            String where = "";
            float[] ll = new float[2];
            if (x.getLatLong(ll)) where = place(ll[0], ll[1]);
            if (when.isEmpty()) return where;
            return where.isEmpty() ? when : when + "  ·  " + where;
        } catch (Exception e) {
            return "";
        }
    }

    private synchronized String place(double lat, double lon) {
        String key = String.format(Locale.US, "%.2f,%.2f", lat, lon);   // about a kilometre
        try {
            if (cache == null) cache = cacheFile.exists()
                    ? new JSONObject(new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8))
                    : new JSONObject();
            if (cache.has(key)) return cache.getString(key);
            if (!Geocoder.isPresent()) return "";
            List<Address> a = new Geocoder(ctx, Locale.US).getFromLocation(lat, lon, 1);
            String name = "";
            if (a != null && !a.isEmpty()) {
                Address ad = a.get(0);
                String town = ad.getLocality() != null ? ad.getLocality() : ad.getSubAdminArea();
                String region = ad.getAdminArea();
                if (ad.getCountryCode() != null && !ad.getCountryCode().equals("US")) region = ad.getCountryName();
                if (town != null && region != null) name = town + ", " + region;
                else if (town != null) name = town;
                else if (region != null) name = region;
            }
            cache.put(key, name);
            try (FileOutputStream out = new FileOutputStream(cacheFile)) {
                out.write(cache.toString().getBytes(StandardCharsets.UTF_8));
            }
            return name;
        } catch (Exception e) {
            return "";
        }
    }
}
