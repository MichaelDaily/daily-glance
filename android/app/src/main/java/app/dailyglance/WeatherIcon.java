package app.dailyglance;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** A drawn weather symbol: sun, moon, cloud, rain, snow, storm or fog, from a WMO code. */
final class WeatherIcon extends View {
    private int code = -1;
    private boolean day = true;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

    WeatherIcon(Context c) {
        super(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    void set(int code, boolean day) {
        this.code = code;
        this.day = day;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (code < 0) return;
        float s = Math.min(getWidth(), getHeight());
        stroke.setStrokeWidth(s * 0.06f);
        boolean clear = code == 0 || code == 1;
        boolean partly = code == 2;
        boolean fog = code == 45 || code == 48;
        boolean snow = (code >= 71 && code <= 77) || code == 85 || code == 86;
        boolean storm = code >= 95;
        boolean rain = !snow && !storm && code >= 51;
        if (clear) { sky(cv, s * 0.5f, s * 0.5f, s * 0.24f, s); return; }
        if (partly) sky(cv, s * 0.36f, s * 0.36f, s * 0.17f, s);
        if (fog) {
            stroke.setColor(0xFFCFD6DE);
            for (int i = 0; i < 3; i++) cv.drawLine(s * 0.15f, s * (0.42f + i * 0.16f), s * 0.85f, s * (0.42f + i * 0.16f), stroke);
            return;
        }
        float top = partly ? s * 0.3f : s * 0.18f;
        cloud(cv, s, top, partly ? 0xFFF2F4F7 : 0xFFDDE3EA);
        float y = top + s * 0.5f;
        if (rain) {
            stroke.setColor(0xFF7FC4FF);
            for (int i = 0; i < 3; i++) { float x = s * (0.32f + i * 0.18f); cv.drawLine(x, y, x - s * 0.06f, y + s * 0.16f, stroke); }
        } else if (snow) {
            fill.setColor(0xFFFFFFFF);
            for (int i = 0; i < 3; i++) cv.drawCircle(s * (0.32f + i * 0.18f), y + s * 0.08f, s * 0.04f, fill);
        } else if (storm) {
            fill.setColor(0xFFFFD24A);
            Path p = new Path();
            p.moveTo(s * 0.52f, y - s * 0.02f); p.lineTo(s * 0.38f, y + s * 0.16f); p.lineTo(s * 0.5f, y + s * 0.16f);
            p.lineTo(s * 0.42f, y + s * 0.32f); p.lineTo(s * 0.64f, y + s * 0.08f); p.lineTo(s * 0.52f, y + s * 0.08f);
            p.lineTo(s * 0.6f, y - s * 0.02f); p.close();
            cv.drawPath(p, fill);
        }
    }

    private void sky(Canvas cv, float cx, float cy, float r, float s) {
        if (day) {
            fill.setColor(0xFFFFC94A);
            stroke.setColor(0xFFFFC94A);
            cv.drawCircle(cx, cy, r, fill);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 4 * i;
                cv.drawLine(cx + (float) Math.cos(a) * r * 1.35f, cy + (float) Math.sin(a) * r * 1.35f,
                        cx + (float) Math.cos(a) * r * 1.75f, cy + (float) Math.sin(a) * r * 1.75f, stroke);
            }
        } else {
            fill.setColor(0xFFE8ECF5);
            Path moon = new Path();
            moon.addCircle(cx, cy, r * 1.15f, Path.Direction.CW);
            Path bite = new Path();
            bite.addCircle(cx + r * 0.6f, cy - r * 0.45f, r * 1.0f, Path.Direction.CW);
            moon.op(bite, Path.Op.DIFFERENCE);
            cv.drawPath(moon, fill);
        }
    }

    private void cloud(Canvas cv, float s, float top, int color) {
        fill.setColor(color);
        cv.drawCircle(s * 0.36f, top + s * 0.28f, s * 0.16f, fill);
        cv.drawCircle(s * 0.56f, top + s * 0.2f, s * 0.21f, fill);
        cv.drawRoundRect(new RectF(s * 0.18f, top + s * 0.24f, s * 0.84f, top + s * 0.44f), s * 0.1f, s * 0.1f, fill);
    }
}
