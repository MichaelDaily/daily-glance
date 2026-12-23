package app.dailyglance;

import android.service.dreams.DreamService;

/** The screensaver: the frame until any key wakes the TV back to where it was. */
public class FrameDream extends DreamService {
    private Frame frame;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        frame = new Frame(this);
        setContentView(frame);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        frame.start();
    }

    @Override
    public void onDreamingStopped() {
        frame.stop();
        super.onDreamingStopped();
    }
}
