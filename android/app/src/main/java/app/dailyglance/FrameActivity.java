package app.dailyglance;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;

/** The frame as an app: opened from its tile, kept awake, Right skips a picture, Up favorites the art, Down never shows it again, Back leaves. */
public class FrameActivity extends Activity {
    private Frame frame;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        frame = new Frame(this);
        setContentView(frame);
    }

    @Override protected void onResume() { super.onResume(); frame.start(); }
    @Override protected void onPause() { frame.stop(); super.onPause(); }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_NEXT) { frame.next(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { frame.rate(false); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_UP) { frame.rate(true); return true; }
        return super.onKeyDown(code, e);
    }
}
