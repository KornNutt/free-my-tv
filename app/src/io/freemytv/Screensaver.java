package io.freemytv;

import android.service.dreams.DreamService;
import android.view.KeyEvent;

/**
 * The Free My TV screensaver (enabled in Free My TV mode via `settings put secure screensaver_components`). The system
 * still decides when it starts and when the TV turns off (e.g. after 10 min idle, then 2 h later), as before: the app
 * doesn't change those timings. Any key exits; with Watch from the screensaver on (Home Settings), OK first opens the
 * title on screen in its app.
 */
public class Screensaver extends DreamService {
    private DreamView view;
    private LiveVideo.PlayerView video;

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        Watchdog.install(this);
        Ui.init(this);
        // Also here, not only when the home screen resumes: on Android 11 the dream is in the main process, and a TV
        // that idles here would go days without the home screen's check. ScreensaverAlone has reloaded the settings.
        ImmichPhotos.syncIfDue(this, null);
        setInteractive(Prefs.saverWatch());   // interactive: the keys come here instead of waking the TV
        setFullscreen(true);
        setScreenBright(true);
        video = new LiveVideo.PlayerView(this);
        view = new DreamView(this);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(video);
        root.addView(view);
        setContentView(root);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isInteractive()) return super.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        // OK acts when it's released, so the app it opens doesn't get the release; any other key closes at once.
        if (ok ? event.getAction() == KeyEvent.ACTION_UP : event.getAction() == KeyEvent.ACTION_DOWN) {
            if (ok && view != null) view.watch();
            finish();
        }
        return true;
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        if (video != null) video.start();
        if (view != null) view.start();
    }

    @Override public void onDreamingStopped() {
        if (video != null) video.stop();
        if (view != null) view.stop();
        super.onDreamingStopped();
    }

    @Override public void onDetachedFromWindow() {
        if (video != null) video.stop();
        if (view != null) view.stop();
        super.onDetachedFromWindow();
    }
}
