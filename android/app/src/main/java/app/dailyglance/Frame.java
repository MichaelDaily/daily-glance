package app.dailyglance;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The whole display: a slideshow behind a clock, the weather, today's events and reminders. */
final class Frame extends FrameLayout {

    static final String TAG = "DailyGlance";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private ExecutorService bg;
    private final File files;
    private final Random random = new Random();

    // Views
    // Two slides that cross-fade; each holds the blurred photo full-screen and the sharp photo on the right.
    private final FrameLayout[] slides = new FrameLayout[2];
    private final ImageView[] pics = new ImageView[2], backs = new ImageView[2];
    private int front = 0;
    private final LinearLayout panel, side;
    private final GradientDrawable panelBg, edgeBg;
    private int tint = 0xFF181C22;
    private ValueAnimator tintAnim;
    private final WeatherIcon icon, iconTomorrow;
    private final TextView clock, date, weatherNow, weatherCond, weatherToday, weatherSun, weatherTomorrow, caption, status;
    private final Memory memory;

    // State, written on the background thread and read on the UI thread through post()
    private volatile Config cfg = new Config();
    private long cfgStamp = -1;
    private volatile Config.Profile profile;
    private volatile List<Event> events = new ArrayList<>();
    private volatile Weather weather;
    private volatile List<String> reminders = new ArrayList<>();
    private List<Art.Piece> art = new ArrayList<>();
    private final List<File> photoDeck = new ArrayList<>();
    private final List<Art.Piece> artDeck = new ArrayList<>();
    private int slot = 0;
    private CalDav cal;
    private volatile List<Contacts.Birthday> birthdays = new ArrayList<>();
    private long bdayAt;
    private String bdayErr = "";
    private boolean cacheLoaded;
    private String calKey = "";
    private long weatherAt, calAt, artAt;
    private String weatherErr = "", calErr = "", artErr = "", slideErr = "";
    private boolean running;
    private volatile Art.Piece current;          // the museum piece on screen, for Up and Down

    Frame(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
        File ext = c.getExternalFilesDir(null);
        files = ext != null ? ext : c.getFilesDir();
        new File(files, "photos/work").mkdirs();
        new File(files, "photos/family").mkdirs();
        new File(files, "photos/art").mkdirs();
        memory = new Memory(c, files);

        // Each slide: the photo blurred across the whole screen (it shows through the panel like frosted
        // glass), and the whole photo, sharp, in the right two thirds.
        for (int i = 0; i < 2; i++) {
            slides[i] = new FrameLayout(c);
            slides[i].setAlpha(0f);
            backs[i] = new ImageView(c);
            backs[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
            backs[i].setAlpha(0.55f);
            slides[i].addView(backs[i], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            LinearLayout r = new LinearLayout(c);
            r.addView(new View(c), new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            pics[i] = new ImageView(c);
            pics[i].setScaleType(ImageView.ScaleType.FIT_CENTER);
            r.addView(pics[i], new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 2f));
            slides[i].addView(r, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            addView(slides[i], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        // The panel: a tint taken from the photo, more see-through toward the picture, then a soft edge into it.
        LinearLayout row = new LinearLayout(c);
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        panel = column();
        panel.setPadding(dp(30), dp(24), dp(14), dp(18));
        panel.setClipToPadding(false);   // the anti-burn-in drift must not shave the first letter off
        panelBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xF0181C22, 0xC8181C22});
        panel.setBackground(panelBg);
        row.addView(panel, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        FrameLayout rest = new FrameLayout(c);
        row.addView(rest, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 2f));
        edgeBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xC8181C22, 0x00181C22});
        View edge = new View(c);
        edge.setBackground(edgeBg);
        rest.addView(edge, new LayoutParams(dp(70), LayoutParams.MATCH_PARENT));

        // Weather: icon and temperature, today's range, sunrise and sunset, tomorrow.
        LinearLayout wRow = new LinearLayout(c);
        wRow.setGravity(Gravity.CENTER_VERTICAL);
        icon = new WeatherIcon(c);
        wRow.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));
        LinearLayout wCol = column();
        weatherNow = text(32, false);
        weatherNow.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        weatherNow.setIncludeFontPadding(false);
        weatherCond = text(14, false);
        weatherCond.setAlpha(0.85f);
        wCol.addView(weatherNow);
        wCol.addView(weatherCond);
        LinearLayout.LayoutParams wcl = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        wcl.leftMargin = dp(12);
        wRow.addView(wCol, wcl);
        panel.addView(wRow);
        weatherToday = text(14, false);
        weatherToday.setPadding(0, dp(6), 0, 0);
        panel.addView(weatherToday);
        weatherSun = text(12, false);
        weatherSun.setAlpha(0.7f);
        panel.addView(weatherSun);
        LinearLayout tRow = new LinearLayout(c);
        tRow.setGravity(Gravity.CENTER_VERTICAL);
        tRow.setPadding(0, dp(4), 0, 0);
        iconTomorrow = new WeatherIcon(c);
        tRow.addView(iconTomorrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
        weatherTomorrow = text(13, false);
        weatherTomorrow.setAlpha(0.8f);
        weatherTomorrow.setPadding(dp(6), 0, 0, 0);
        tRow.addView(weatherTomorrow);
        panel.addView(tRow);

        clock = text(62, false);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        cl.topMargin = dp(16);
        panel.addView(clock, cl);
        date = text(17, true);
        panel.addView(date);

        side = column();
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        sl.topMargin = dp(14);
        panel.addView(side, sl);

        caption = text(12, false);
        caption.setAlpha(0.75f);
        caption.setMaxLines(2);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        panel.addView(caption);

        status = text(11, false);
        status.setTextColor(0xFFFFD27A);
        status.setMaxLines(3);
        panel.addView(status);
    }

    // ---- lifecycle -------------------------------------------------------------------------

    void start() {
        if (running) return;
        running = true;
        bg = Executors.newSingleThreadExecutor();
        tickClock.run();
        bg.execute(this::refresh);
        ui.postDelayed(tickMinute, 60_000);
        ui.post(nextSlide);
    }

    void stop() {
        running = false;
        ui.removeCallbacksAndMessages(null);
        if (bg != null) bg.shutdownNow();
    }

    /** Skip to the next picture (Right on the remote, in the app). */
    void next() {
        ui.removeCallbacks(nextSlide);
        ui.post(nextSlide);
    }

    private final Runnable tickClock = new Runnable() {
        @Override public void run() {
            LocalDateTime now = LocalDateTime.now();
            clock.setText(now.format(DateTimeFormatter.ofPattern("h:mm", Locale.US)));
            date.setText(now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)));
            if (running) ui.postDelayed(this, 1000 * (61 - now.getSecond()));
        }
    };

    private final Runnable tickMinute = new Runnable() {
        @Override public void run() {
            // Move the text a little every minute so nothing burns into the panel.
            side.animate().translationX(dp(random.nextInt(7) - 3)).translationY(dp(random.nextInt(7) - 3)).setDuration(2000).start();
            if (bg != null && !bg.isShutdown()) bg.execute(Frame.this::refresh);
            if (running) ui.postDelayed(this, 60_000);
        }
    };

    private final Runnable nextSlide = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (bg != null && !bg.isShutdown()) bg.execute(Frame.this::loadSlide);
            ui.postDelayed(this, cfg.slideSeconds * 1000L);
        }
    };

    // ---- background work -------------------------------------------------------------------

    private void refresh() {
        try {
            long now = System.currentTimeMillis();
            File cf = new File(files, "config.json");
            long stamp = cf.exists() ? cf.lastModified() : 0;
            if (stamp != cfgStamp) {
                cfg = Config.load(cf);
                cfgStamp = stamp;
                weatherAt = calAt = artAt = 0;
                art = new ArrayList<>();
                artDeck.clear();
                photoDeck.clear();
            }
            Config c = cfg;
            String key = c.appleId + "\n" + c.appPassword;
            if (!key.equals(calKey)) { cal = null; calKey = key; calAt = 0; bdayAt = 0; }
            // Until iCloud answers, use what it said last time, so the right profile and events show at once.
            if (!cacheLoaded) { cacheLoaded = true; loadCache(); }

            if (now - weatherAt > 20 * 60_000L) {
                try { weather = Weather.fetch(c); weatherErr = ""; weatherAt = now; }
                catch (Exception e) { weatherErr = "Weather: " + e.getMessage(); weatherAt = now - 15 * 60_000L; Log.w(TAG, weatherErr); }
            }
            if (now - calAt > 10 * 60_000L) {
                if (c.appleId.isEmpty() || c.appPassword.isEmpty()) {
                    events = new ArrayList<>();
                    calErr = "Calendar: add your Apple ID and app-specific password to config.json";
                    calAt = now;
                } else {
                    try {
                        if (cal == null) cal = new CalDav(c.appleId, c.appPassword);
                        ZoneId z = ZoneId.systemDefault();
                        ZonedDateTime from = LocalDate.now(z).atStartOfDay(z);
                        List<String> wanted = new ArrayList<>();
                        if (!c.work.calendars.isEmpty() && !c.home.calendars.isEmpty() && !c.ptoCalendars.isEmpty()) {
                            wanted.addAll(c.work.calendars); wanted.addAll(c.home.calendars); wanted.addAll(c.ptoCalendars);
                            wanted.addAll(c.work.busyCalendars); wanted.addAll(c.home.busyCalendars);
                            wanted.addAll(c.countdownCalendars);
                        }
                        List<Event> got = cal.events(wanted, from, from.plusDays(Math.max(2, c.countdownDays + 1)), z);
                        Collections.sort(got);
                        events = got;
                        calErr = "";
                        saveCache();
                        calAt = now;
                    } catch (Exception e) {
                        calErr = "Calendar: " + e.getMessage();
                        calAt = now - 7 * 60_000L;
                        Log.w(TAG, calErr, e);
                    }
                }
            }
            if (c.birthdays && cal != null && calErr.isEmpty() && now - bdayAt > 6 * 3600_000L) {
                try { birthdays = new Contacts(cal).birthdays(c.birthdayGroup); bdayErr = ""; bdayAt = now; saveCache(); }
                catch (Exception e) { bdayErr = "Birthdays: " + e.getMessage(); bdayAt = now - 6 * 3600_000L + 30 * 60_000L; Log.w(TAG, bdayErr); }
            }
            if (!c.birthdays) birthdays = new ArrayList<>();
            Config.Profile p = Rules.pick(c, LocalDateTime.now(), events);
            boolean first = profile == null;
            boolean changed = !first && !profile.name.equals(p.name);
            profile = p;
            if (changed || first) { photoDeck.clear(); slot = 0; }

            if (p.art && (art.isEmpty() || now - artAt > 6 * 3600_000L)) {
                try { List<Art.Piece> a = Art.list(c, 100); if (!a.isEmpty()) { art = a; artDeck.clear(); } artErr = a.isEmpty() ? "Art: nothing matches the styles in config.json" : ""; artAt = now; }
                catch (Exception e) { artErr = "Art: " + e.getMessage(); artAt = now - 6 * 3600_000L + 10 * 60_000L; Log.w(TAG, artErr); }
            }
            reminders = readReminders();
            writeStatus(c, p);
            ui.post(this::showInfo);
            if (changed) ui.post(this::next);
        } catch (Throwable t) {
            Log.e(TAG, "refresh failed", t);
        }
    }

    private void loadSlide() {
        try {
            Config.Profile p = profile;
            if (p == null) return;
            if (photoDeck.isEmpty()) {
                photoDeck.addAll(photos(p));
                // A profile with no photos of its own borrows the other one's, so the screen never sits on old art.
                if (photoDeck.isEmpty() && !(p.art && !art.isEmpty())) photoDeck.addAll(photos(p == cfg.work ? cfg.home : cfg.work));
            }
            if (p.art && artDeck.isEmpty()) fillArtDeck();
            boolean useArt = p.art && !artDeck.isEmpty();
            boolean usePhoto = !photoDeck.isEmpty();
            boolean photoTurn = usePhoto && (!useArt || slot % (p.artPerPhoto + 1) == p.artPerPhoto);
            slot++;
            File f = null;
            String cap = "";
            if (photoTurn) {
                current = null;
                f = photoDeck.remove(random.nextInt(photoDeck.size()));
                cap = memory.describe(f);
            } else if (useArt) {
                Art.Piece a = artDeck.remove(random.nextInt(artDeck.size()));
                try {
                    f = Art.image(a, new File(getContext().getCacheDir(), "art"));
                    current = a.file == null ? a : null;
                    cap = a.file != null ? "" : a.title + (a.artist.isEmpty() ? "" : " — " + a.artist) + (a.date.isEmpty() ? "" : ", " + a.date);
                } catch (Exception e) {
                    slideErr = "Art image: " + e.getMessage();
                    if (!photoDeck.isEmpty()) { f = photoDeck.remove(random.nextInt(photoDeck.size())); cap = ""; }
                }
            }
            if (f == null) {
                current = null;
                ui.post(this::showNothing);
                return;
            }
            Bitmap b = decode(f, 1920, 1080);
            if (b == null) { slideErr = "Could not open " + f.getName(); return; }
            slideErr = "";
            final String caption = cap;
            // A tiny copy stretched back up is a soft blur, cheap enough for a 2 GB TV; it also gives the tint.
            Bitmap blur = Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() / 48), Math.max(1, b.getHeight() / 48), true);
            int t = tintFor(blur);
            ui.post(() -> show(b, blur, t, caption));
        } catch (Throwable t) {
            Log.e(TAG, "slide failed", t);
        }
    }

    /** Museum pieces not skipped (favorites three times over) plus the TV's own art folder. */
    private void fillArtDeck() {
        List<String> skip = lines("art-skip.txt"), fav = lines("art-fav.txt");
        for (Art.Piece a : art) {
            if (skip.contains(a.id)) continue;
            artDeck.add(a);
            if (fav.contains(a.id)) { artDeck.add(a); artDeck.add(a); }
        }
        File[] own = new File(files, "photos/art").listFiles();
        if (own != null) for (File f : own) {
            String n = f.getName().toLowerCase(Locale.US);
            if (!(n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))) continue;
            Art.Piece a = new Art.Piece();
            a.id = "own:" + f.getName(); a.title = ""; a.artist = ""; a.date = ""; a.file = f;
            artDeck.add(a);
        }
    }

    private List<String> lines(String name) {
        try {
            File f = new File(files, name);
            if (!f.exists()) return new ArrayList<>();
            List<String> out = new ArrayList<>();
            for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) if (!l.trim().isEmpty()) out.add(l.trim());
            return out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** Down on the remote: never show this piece again. Up: show it more often. */
    void rate(boolean like) {
        Art.Piece a = current;
        if (a == null) { flash("Up and Down rate museum art only"); return; }
        if (bg == null || bg.isShutdown()) return;
        bg.execute(() -> {
            try (FileOutputStream out = new FileOutputStream(new File(files, like ? "art-fav.txt" : "art-skip.txt"), true)) {
                out.write((a.id + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
            artDeck.removeIf(x -> x.id.equals(a.id));
            if (like) { artDeck.add(a); artDeck.add(a); }
        });
        flash(like ? "Favorite: you'll see this more often" : "Skipped: you won't see this again");
        if (!like) next();
    }

    private void flash(String msg) {
        caption.setText(msg);
    }

    private List<File> photos(Config.Profile p) {
        List<File> out = new ArrayList<>();
        File[] all = new File(files, "photos/" + p.photos).listFiles();
        if (all != null) for (File f : all) {
            String n = f.getName().toLowerCase(Locale.US);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")) out.add(f);
        }
        return out;
    }

    private static Bitmap decode(File f, int maxW, int maxH) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        int s = 1;
        while (o.outWidth / (s * 2) >= maxW || o.outHeight / (s * 2) >= maxH) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) return null;
        // Phone photos keep "which way is up" in EXIF; the pixels themselves may lie on their side.
        int deg = 0;
        try {
            switch (new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90: deg = 90; break;
                case ExifInterface.ORIENTATION_ROTATE_180: deg = 180; break;
                case ExifInterface.ORIENTATION_ROTATE_270: deg = 270; break;
                default: break;
            }
        } catch (Exception ignored) { }
        if (deg == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(deg);
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    private List<String> readReminders() {
        List<String> out = new ArrayList<>();
        File f = new File(files, "reminders.json");
        if (!f.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                Object x = a.get(i);
                if (x instanceof JSONObject) {
                    JSONObject o = (JSONObject) x;
                    String t = o.optString("title", "");
                    String due = o.optString("due", "");
                    if (!t.isEmpty()) out.add(due.isEmpty() ? t : t + "  ·  " + due);
                } else if (!String.valueOf(x).trim().isEmpty()) {
                    out.add(String.valueOf(x).trim());
                }
            }
        } catch (Exception e) {
            out.add("(reminders.json could not be read)");
        }
        return out;
    }

    private void writeStatus(Config c, Config.Profile p) {
        StringBuilder s = new StringBuilder();
        s.append("app version: ").append(BuildConfig.VERSION_NAME).append('\n');
        s.append("time: ").append(LocalDateTime.now().withNano(0)).append('\n');
        s.append("profile: ").append(p.name).append(" (").append(Rules.reason).append(")\n");
        if (c.error != null) s.append(c.error).append('\n');
        s.append("weather: ").append(weatherErr.isEmpty() ? (weather == null ? "not yet" : weather.temp + "° " + Weather.describe(weather.code)) : weatherErr).append('\n');
        if (cal != null && !cal.calendars.isEmpty())
            s.append("calendars on this Apple ID: ").append(String.join(", ", cal.calendars.keySet())).append('\n');
        s.append("calendar: ").append(calErr.isEmpty() ? events.size() + " events in the next " + c.countdownDays + " days" : calErr).append('\n');
        s.append("birthdays: ").append(!c.birthdays ? "off" : !bdayErr.isEmpty() ? bdayErr : birthdays.size() + " contacts with a birthday").append('\n');
        s.append("art: ").append(!(c.work.art || c.home.art) ? "off" : artErr.isEmpty() ? art.size() + " pieces listed" : artErr).append('\n');
        s.append("photos: work ").append(photos(c.work).size()).append(", family ").append(photos(c.home).size()).append('\n');
        s.append("reminders: ").append(reminders.size()).append('\n');
        if (!slideErr.isEmpty()) s.append(slideErr).append('\n');
        try (FileOutputStream out = new FileOutputStream(new File(files, "status.txt"))) {
            out.write(s.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
        Log.i(TAG, s.toString());
    }

    // ---- UI ----------------------------------------------------------------------------------

    private void show(Bitmap b, Bitmap blur, int tint, String cap) {
        // A fade still running from the last picture must not clear this one when it ends: stop it first.
        // (A cancelled animation does not run its end action.)
        for (FrameLayout s : slides) s.animate().cancel();
        int n = 1 - front, o = front;
        FrameLayout next = slides[n], old = slides[o];
        if (old.getAlpha() > 0f) old.setAlpha(1f);
        pics[n].setImageBitmap(b);
        backs[n].setImageBitmap(blur);
        next.bringToFront();
        for (int i = 0; i < getChildCount(); i++) { View v = getChildAt(i); if (v != slides[0] && v != slides[1]) v.bringToFront(); }
        next.setAlpha(0f);
        front = n;
        next.animate().alpha(1f).setDuration(1500).withEndAction(() -> {
            if (front != n) return;
            old.setAlpha(0f);
            pics[o].setImageDrawable(null);
            backs[o].setImageDrawable(null);
        }).start();
        caption.setText(cap);
        tintTo(tint);
    }

    /** No photo anywhere: fade out whatever was showing and say how to add some. */
    private void showNothing() {
        for (FrameLayout s : slides) s.animate().cancel();
        for (int i = 0; i < 2; i++) {
            FrameLayout s = slides[i];
            int k = i;
            s.animate().alpha(0f).setDuration(800).withEndAction(() -> {
                if (s.getAlpha() > 0f) return;   // a new picture arrived meanwhile
                pics[k].setImageDrawable(null);
                backs[k].setImageDrawable(null);
            }).start();
        }
        caption.setText("No photos yet: send some with daily-glance/glance.sh photos");
        tintTo(mood(0xFF2A3340));
    }

    /** Fade the panel and its edge to a new colour. */
    private void tintTo(int target) {
        if (tintAnim != null) tintAnim.cancel();
        int from = tint;
        tintAnim = ValueAnimator.ofObject(new ArgbEvaluator(), from, target);
        tintAnim.setDuration(1500);
        tintAnim.addUpdateListener(a -> {
            int c = (int) a.getAnimatedValue();
            tint = c;
            int rgb = c & 0x00FFFFFF;
            panelBg.setColors(new int[]{0xF0000000 | rgb, 0xC0000000 | rgb});
            edgeBg.setColors(new int[]{0xC0000000 | rgb, rgb});
        });
        tintAnim.start();
    }

    /**
     * The panel colour for a photo: its most colourful tone, kept dark enough for white text, then nudged
     * cooler for Work and warmer for Home.
     */
    private int tintFor(Bitmap small) {
        float[] hsv = new float[3];
        double x = 0, y = 0, sat = 0, weight = 0;
        for (int i = 0; i < small.getWidth(); i++) for (int j = 0; j < small.getHeight(); j++) {
            Color.colorToHSV(small.getPixel(i, j), hsv);
            double w = hsv[1] * hsv[2] + 0.02;
            double a = Math.toRadians(hsv[0]);
            x += Math.cos(a) * w; y += Math.sin(a) * w;
            sat += hsv[1] * w; weight += w;
        }
        float hue = (float) ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
        float s = (float) Math.max(0.25, Math.min(0.6, sat / weight));
        return mood(Color.HSVToColor(new float[]{hue, s, 0.26f}));
    }

    private int mood(int c) {
        Config.Profile p = profile;
        boolean work = p != null && "work".equals(p.name);
        int toward = work ? 0xFF14263F : 0xFF3D2412;
        return blend(c, toward, 0.3f);
    }

    private static int blend(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * (1 - t) + Color.red(b) * t),
                Math.round(Color.green(a) * (1 - t) + Color.green(b) * t),
                Math.round(Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    private int accent() {
        Config.Profile p = profile;
        return p != null && "work".equals(p.name) ? 0xFF9CCBFF : 0xFFFFCF94;
    }

    private void showInfo() {
        Config.Profile p = profile;
        Config c = cfg;
        if (p == null) return;
        date.setTextColor(accent());

        Weather w = weather;
        boolean ww = p.weather && w != null;
        icon.set(ww ? w.code : -1, w == null || w.day);
        iconTomorrow.set(ww ? w.codeTomorrow : -1, true);
        weatherNow.setText(ww ? w.temp + "°" : "");
        weatherCond.setText(ww ? Weather.describe(w.code) : "");
        weatherToday.setText(ww ? "H " + w.hi + "°   L " + w.lo + "°" + (w.rain >= 20 ? "   ·   Rain " + w.rain + "%" : "") : "");
        weatherSun.setText(ww && !w.sunrise.isEmpty() ? "Sunrise " + w.sunrise + "   ·   Sunset " + w.sunset : "");
        weatherTomorrow.setText(ww ? "Tomorrow  " + w.hiTomorrow + "° / " + w.loTomorrow + "°  " + Weather.describe(w.codeTomorrow)
                + (w.rainTomorrow >= 20 ? "  ·  " + w.rainTomorrow + "%" : "") : "");

        side.removeAllViews();
        ZoneId z = ZoneId.systemDefault();
        ZonedDateTime now = ZonedDateTime.now(z);
        LocalDate today = now.toLocalDate();
        if (p.events) {
            List<Event> todays = new ArrayList<>(), tomorrows = new ArrayList<>();
            for (Event e : events) {
                boolean busy = Rules.containsIgnoreCase(p.busyCalendars, e.calendar);
                if (!busy && !p.calendars.isEmpty() && !Rules.containsIgnoreCase(p.calendars, e.calendar)) continue;
                if (busy) {
                    // Same time, generic name: the event shows as busy without saying what it is.
                    Event g = new Event();
                    g.calendar = e.calendar; g.title = p.busyLabel; g.allDay = e.allDay; g.start = e.start; g.end = e.end;
                    e = g;
                }
                if (e.coversDay(today) && e.end.isAfter(now)) todays.add(e);
                else if (e.coversDay(today.plusDays(1)) && !e.coversDay(today)) tomorrows.add(e);
            }
            // The event on now, or the next one to start, gets the accent and a countdown.
            Event next = null;
            for (Event e : todays) if (!e.allDay) { next = e; break; }
            int lines = 0;
            if (!todays.isEmpty() || tomorrows.isEmpty()) {
                side.addView(heading("Today"));
                if (todays.isEmpty()) { side.addView(plain("Nothing else today")); lines++; }
                for (Event e : todays) {
                    if (lines >= 6) break;
                    side.addView(eventRow(e, e == next ? until(e, now) : null));
                    lines += e == next ? 2 : 1;
                }
            }
            if (lines < 4 && !tomorrows.isEmpty()) {
                side.addView(heading("Tomorrow"));
                for (Event e : tomorrows) { if (lines >= 6) break; side.addView(eventRow(e, null)); lines++; }
            }
        }
        if (p.reminders && !reminders.isEmpty()) {
            side.addView(heading("Reminders"));
            int n = 0;
            for (String r : reminders) { if (n++ >= 4) break; side.addView(plain("•  " + r)); }
        }
        List<String[]> soon = countdowns(c, p, today);
        if (!soon.isEmpty()) {
            side.addView(heading("Coming up"));
            for (String[] s : soon) side.addView(countdownRow(s[0], s[1]));
        }

        String err = !calErr.isEmpty() ? calErr : !weatherErr.isEmpty() ? weatherErr : !artErr.isEmpty() ? artErr
                : c.error != null ? c.error : "";
        status.setText(err);
    }

    /**
     * "Coming up", Home profile: one-off events on the countdown calendars (all-day or timed, never repeating
     * ones) and birthdays first; the big holidays only fill the spaces left. Work shows just the holidays.
     */
    private List<String[]> countdowns(Config c, Config.Profile p, LocalDate today) {
        final int max = 4;
        List<Object[]> mine = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean home = "home".equals(p.name);
        if (home) {
            for (Event e : events) {
                if (e.recurring || !Rules.containsIgnoreCase(c.countdownCalendars, e.calendar)) continue;
                long d = java.time.temporal.ChronoUnit.DAYS.between(today, e.start.toLocalDate());
                if (d < 1 || d > c.countdownDays || !seen.add(e.title.toLowerCase(Locale.US))) continue;
                mine.add(new Object[]{(int) d, e.title});
            }
            for (Contacts.Birthday b : birthdays) {
                LocalDate next = b.day.atYear(today.getYear());
                if (next.isBefore(today)) next = b.day.atYear(today.getYear() + 1);
                long d = java.time.temporal.ChronoUnit.DAYS.between(today, next);
                if (d > c.countdownDays) continue;
                int age = Contacts.ageOn(b, next);
                String what = age > 0 && age < 120 ? b.name + " turns " + age : b.name + "'s birthday";
                if (d == 0) what = (age > 0 && age < 120 ? b.name + " turns " + age : "Happy birthday, " + b.name) + " today!";
                if (seen.add(what.toLowerCase(Locale.US))) mine.add(new Object[]{(int) d, what});
            }
        }
        mine.sort((x, y) -> Integer.compare((int) x[0], (int) y[0]));
        List<Object[]> found = new ArrayList<>(mine.subList(0, Math.min(max, mine.size())));
        for (int d = 1; d <= c.countdownDays && found.size() < max; d++) {
            String h = bigHoliday(today.plusDays(d));
            if (h != null) found.add(new Object[]{d, h});
        }
        found.sort((x, y) -> Integer.compare((int) x[0], (int) y[0]));
        List<String[]> out = new ArrayList<>();
        for (Object[] f : found) {
            int d = (int) f[0];
            out.add(new String[]{d == 0 ? "Today" : d == 1 ? "Tomorrow" : d + " days", (String) f[1]});
        }
        return out;
    }

    /** The holidays worth counting down to at home, on their actual dates. */
    private static String bigHoliday(LocalDate d) {
        int m = d.getMonthValue(), day = d.getDayOfMonth();
        if (m == 1 && day == 1) return "New Year's Day";
        if (m == 2 && day == 14) return "Valentine's Day";
        if (m == 7 && day == 4) return "Fourth of July";
        if (m == 10 && day == 31) return "Halloween";
        if (m == 12 && day == 25) return "Christmas";
        java.time.DayOfWeek w = d.getDayOfWeek();
        if (m == 5 && w == java.time.DayOfWeek.MONDAY && day > 24) return "Memorial Day";
        if (m == 9 && w == java.time.DayOfWeek.MONDAY && day <= 7) return "Labor Day";
        if (m == 11 && w == java.time.DayOfWeek.THURSDAY && day >= 22 && day <= 28) return "Thanksgiving";
        if (m == 5 && w == java.time.DayOfWeek.SUNDAY && day >= 8 && day <= 14) return "Mother's Day";
        if (m == 6 && w == java.time.DayOfWeek.SUNDAY && day >= 15 && day <= 21) return "Father's Day";
        if (d.equals(easter(d.getYear()))) return "Easter";
        return null;
    }

    private static LocalDate easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451, month = (h + l - 7 * m + 114) / 31, day = (h + l - 7 * m + 114) % 31 + 1;
        return LocalDate.of(y, month, day);
    }

    // ---- last answer from iCloud, kept on the TV ------------------------------------------------

    private void saveCache() {
        try {
            org.json.JSONArray ev = new org.json.JSONArray();
            for (Event e : events) ev.put(new org.json.JSONObject().put("c", e.calendar).put("t", e.title)
                    .put("s", e.start.toString()).put("e", e.end.toString()).put("a", e.allDay).put("r", e.recurring));
            org.json.JSONArray bd = new org.json.JSONArray();
            for (Contacts.Birthday b : birthdays) bd.put(new org.json.JSONObject().put("n", b.name).put("d", b.day.toString()).put("y", b.year));
            String json = new org.json.JSONObject().put("events", ev).put("birthdays", bd).toString();
            File tmp = new File(files, "cache.json.tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) { out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            tmp.renameTo(new File(files, "cache.json"));
        } catch (Exception e) {
            Log.w(TAG, "cache not saved", e);
        }
    }

    private void loadCache() {
        File f = new File(files, "cache.json");
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 2 * 86_400_000L) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
            ZoneId z = ZoneId.systemDefault();
            List<Event> ev = new ArrayList<>();
            org.json.JSONArray a = o.optJSONArray("events");
            for (int i = 0; a != null && i < a.length(); i++) {
                org.json.JSONObject j = a.getJSONObject(i);
                Event e = new Event();
                e.calendar = j.getString("c"); e.title = j.getString("t");
                e.start = ZonedDateTime.parse(j.getString("s")).withZoneSameInstant(z);
                e.end = ZonedDateTime.parse(j.getString("e")).withZoneSameInstant(z);
                e.allDay = j.optBoolean("a"); e.recurring = j.optBoolean("r");
                ev.add(e);
            }
            List<Contacts.Birthday> bd = new ArrayList<>();
            org.json.JSONArray b = o.optJSONArray("birthdays");
            for (int i = 0; b != null && i < b.length(); i++) {
                org.json.JSONObject j = b.getJSONObject(i);
                Contacts.Birthday x = new Contacts.Birthday();
                x.name = j.getString("n"); x.day = java.time.MonthDay.parse(j.getString("d")); x.year = j.optInt("y");
                bd.add(x);
            }
            Collections.sort(ev);
            events = ev;
            birthdays = bd;
        } catch (Exception e) {
            Log.w(TAG, "cache unreadable", e);
        }
    }

    private static String until(Event e, ZonedDateTime now) {
        if (!e.start.isAfter(now)) return "Now";
        long m = java.time.Duration.between(now, e.start).toMinutes() + 1;
        if (m < 60) return "In " + m + " min";
        long h = m / 60, r = m % 60;
        return "In " + h + " h" + (r > 0 ? " " + r + " min" : "");
    }

    private static int calendarColor(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.contains("work")) return 0xFF5AA9FF;
        if (n.contains("family") || n.contains("home")) return 0xFFFFA94D;
        int[] more = {0xFF7EE0A1, 0xFFE58BFF, 0xFFFF7A85, 0xFF6FE3E3};
        return more[Math.abs(n.hashCode()) % more.length];
    }

    private View eventRow(Event e, String countdown) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(3), 0, dp(3));
        View dot = new View(getContext());
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(calendarColor(e.calendar));
        dot.setBackground(g);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(8), dp(8));
        dl.rightMargin = dp(10);
        r.addView(dot, dl);
        TextView t = text(13, false);
        t.setText(e.allDay ? "All day" : e.start.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)));
        t.setAlpha(0.7f);
        r.addView(t, new LinearLayout.LayoutParams(dp(64), LayoutParams.WRAP_CONTENT));
        LinearLayout col = column();
        TextView title = text(16, countdown != null);
        title.setText(e.title);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (countdown != null) title.setTextColor(accent());
        col.addView(title);
        if (countdown != null) {
            TextView cd = text(12, false);
            cd.setText(countdown);
            cd.setTextColor(accent());
            cd.setAlpha(0.85f);
            col.addView(cd);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private View countdownRow(String when, String what) {
        LinearLayout r = new LinearLayout(getContext());
        r.setPadding(0, dp(2), 0, dp(2));
        TextView a = text(14, true);
        a.setText(when);
        a.setTextColor(accent());
        r.addView(a, new LinearLayout.LayoutParams(dp(82), LayoutParams.WRAP_CONTENT));
        TextView b = text(14, false);
        b.setText(what);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(b, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private TextView heading(String s) {
        TextView t = text(12, true);
        t.setText(s.toUpperCase(Locale.US));
        t.setLetterSpacing(0.1f);
        t.setTextColor(accent());
        t.setAlpha(0.9f);
        t.setPadding(0, side.getChildCount() == 0 ? 0 : dp(12), 0, dp(3));
        return t;
    }

    private TextView plain(String s) {
        TextView t = text(15, false);
        t.setText(s);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    private TextView text(float sp, boolean bold) {
        TextView t = new TextView(getContext());
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setShadowLayer(dp(4), 0, dp(1), 0x88000000);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
