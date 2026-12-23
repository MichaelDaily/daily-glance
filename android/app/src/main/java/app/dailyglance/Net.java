package app.dailyglance;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Plain GETs for the weather, the art list and the art images. */
final class Net {
    static final String AGENT = "DailyGlance/1.6 (Android TV home display)";
    static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build();

    static String get(String url) throws IOException {
        Request req = new Request.Builder().url(url).header("User-Agent", AGENT).header("AIC-User-Agent", AGENT).build();
        try (Response r = HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("HTTP " + r.code() + " from " + req.url().host());
            return r.body().string();
        }
    }

    static void download(String url, File to) throws IOException {
        Request req = new Request.Builder().url(url).header("User-Agent", AGENT).header("AIC-User-Agent", AGENT).build();
        File tmp = new File(to.getPath() + ".part");
        try (Response r = HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("HTTP " + r.code() + " from " + req.url().host());
            try (InputStream in = r.body().byteStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
        }
        if (!tmp.renameTo(to)) throw new IOException("could not save " + to.getName());
    }
}
