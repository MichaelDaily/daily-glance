package app.dailyglance;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Art from the Art Institute of Chicago (free, no key), filtered by style and year. Public-domain works come
 * at full size; works still under copyright only at 843 px wide, which the museum allows for viewing.
 * Each image is downloaded once into the cache and reused.
 */
final class Art {

    static final class Piece {
        String id, title, artist, date;
        boolean publicDomain;
        File file;               // set for pictures from the TV's own art folder
    }

    private static final String SEARCH = "https://api.artic.edu/api/v1/artworks/search";
    private static final String IMAGE = "https://www.artic.edu/iiif/2/%s/full/%d,/0/default.jpg";

    static List<Piece> list(Config c, int count) throws Exception {
        StringBuilder q = new StringBuilder("{\"query\":{\"bool\":{\"must\":[");
        q.append("{\"exists\":{\"field\":\"image_id\"}},");
        q.append("{\"terms\":{\"artwork_type_title.keyword\":[\"Painting\",\"Print\",\"Drawing and Watercolor\"]}},");
        q.append("{\"range\":{\"date_start\":{\"gte\":").append(c.artYearFrom).append("}}}");
        if (!c.artCopyrighted) q.append(",{\"term\":{\"is_public_domain\":true}}");
        q.append("]");
        if (!c.artStyles.isEmpty()) {
            q.append(",\"should\":[");
            for (int i = 0; i < c.artStyles.size(); i++) {
                if (i > 0) q.append(',');
                q.append("{\"match_phrase\":{\"style_title\":").append(JSONObject.quote(c.artStyles.get(i))).append("}}");
            }
            q.append("],\"minimum_should_match\":1");
        }
        q.append("}}}");
        String params = URLEncoder.encode(q.toString(), "UTF-8");
        String fields = "&fields=id,title,artist_title,date_display,image_id,is_public_domain";
        int total = new JSONObject(Net.get(SEARCH + "?params=" + params + "&limit=0"))
                .getJSONObject("pagination").optInt("total", 0);
        if (total == 0) return new ArrayList<>();
        int pages = Math.max(1, Math.min(total, 1000) / count);
        int page = 1 + new Random().nextInt(pages);
        JSONArray data = new JSONObject(Net.get(SEARCH + "?params=" + params + fields + "&limit=" + count + "&page=" + page))
                .getJSONArray("data");
        List<Piece> out = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject a = data.getJSONObject(i);
            if (a.isNull("image_id") || a.optString("image_id", "").isEmpty()) continue;
            Piece p = new Piece();
            p.id = a.optString("image_id");
            p.title = a.optString("title", "");
            p.artist = a.isNull("artist_title") ? "" : a.optString("artist_title", "");
            p.date = a.isNull("date_display") ? "" : a.optString("date_display", "");
            p.publicDomain = a.optBoolean("is_public_domain", false);
            out.add(p);
        }
        return out;
    }

    /** The piece's image in the cache, downloaded first if needed; the cache keeps the newest 120. */
    static File image(Piece p, File dir) throws Exception {
        if (p.file != null) return p.file;
        dir.mkdirs();
        File f = new File(dir, p.id.replaceAll("[^A-Za-z0-9-]", "") + ".jpg");
        if (!f.exists()) {
            Net.download(String.format(java.util.Locale.US, IMAGE, p.id, p.publicDomain ? 1686 : 843), f);
            File[] all = dir.listFiles((d, n) -> n.endsWith(".jpg"));
            if (all != null && all.length > 120) {
                Arrays.sort(all, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
                for (int i = 0; i < all.length - 120; i++) all[i].delete();
            }
        } else {
            f.setLastModified(System.currentTimeMillis());
        }
        return f;
    }
}
