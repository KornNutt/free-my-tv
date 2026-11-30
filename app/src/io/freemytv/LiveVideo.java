package io.freemytv;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Hardware-decoded silent 4K looping video wallpapers for Home and Screensaver.
 * Videos live in Android/data/io.freemytv/files/videos/ (pushed via tools/videos.py).
 * Releases MediaPlayer and Surface immediately in stop() so streaming apps keep full hardware decode capacity.
 */
final class LiveVideo {
    private LiveVideo() {}

    private static int rotateIndex;

    /** App external videos folder (adb-writable without storage permissions). */
    static File dir(Context c) {
        File ext = c.getExternalFilesDir("videos");
        if (ext != null) return ext;
        return new File(c.getFilesDir(), "videos");
    }

    /** Sorted playable .mp4 / .mov clips on the TV. */
    static List<File> files(Context c) {
        List<File> out = new ArrayList<>();
        collect(c.getExternalFilesDir("videos"), out);
        if (out.isEmpty()) collect(new File(c.getFilesDir(), "videos"), out);
        Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    private static void collect(File folder, List<File> out) {
        if (folder == null || !folder.isDirectory()) return;
        File[] list = folder.listFiles();
        if (list == null) return;
        Arrays.sort(list, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : list) {
            if (!f.isFile() || f.length() <= 0) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.startsWith(".")) continue;
            if (n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".m4v") || n.endsWith(".webm")) {
                out.add(f);
            }
        }
    }

    /** True when a live video wallpaper should play behind Home / Screensaver. */
    static boolean active(Context c) {
        return !"off".equals(Prefs.liveVideo()) && !files(c).isEmpty();
    }

    /** Chooses the active clip (exact match or next in rotation for "auto"). */
    static synchronized File pick(Context c, boolean advance) {
        List<File> list = files(c);
        if (list.isEmpty()) return null;
        String sel = Prefs.liveVideo();
        if (!"auto".equals(sel) && !"off".equals(sel)) {
            for (File f : list) if (f.getName().equals(sel)) return f;
        }
        int idx = Math.floorMod(rotateIndex, list.size());
        if (advance && list.size() > 1) rotateIndex = (idx + 1) % list.size();
        return list.get(idx);
    }

    /** Clean human-readable label from filenames like "01-earth-aurora-orbit-4k.mp4". */
    static String label(File f) {
        if (f == null) return "";
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        name = name.replaceFirst("^\\d+[-_\\s]+", "");
        name = name.replaceFirst("(?i)[-_\\s]+(4k|1080p|uhd|loop)$", "");
        String[] parts = name.split("[-_]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            if (p.equalsIgnoreCase("iss") || p.equalsIgnoreCase("nasa")) {
                sb.append(p.toUpperCase(Locale.ROOT));
            } else {
                sb.append(Character.toUpperCase(p.charAt(0)));
                if (p.length() > 1) sb.append(p.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.length() > 0 ? sb.toString() : f.getName();
    }

    /** Full-screen silent TextureView player with center-crop scaling and strict decoder cleanup. */
    static final class PlayerView extends TextureView implements TextureView.SurfaceTextureListener {
        private static final long ROTATE_MS = 90_000L;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable rotateTask = this::rotateNext;
        private MediaPlayer player;
        private Surface surface;
        private boolean started;
        private int videoW, videoH;
        private File currentFile;

        PlayerView(Context c) {
            super(c);
            setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setSurfaceTextureListener(this);
            setAlpha(0f);
            setVisibility(GONE);
        }

        void start() {
            if (started) return;
            if (!active(getContext())) {
                stop();
                return;
            }
            started = true;
            setVisibility(VISIBLE);
            if (isAvailable()) open(getSurfaceTexture(), true);
        }

        void stop() {
            started = false;
            handler.removeCallbacks(rotateTask);
            releasePlayer();
            if (surface != null) {
                try { surface.release(); } catch (RuntimeException ignored) {}
                surface = null;
            }
            animate().cancel();
            setAlpha(0f);
            setVisibility(GONE);
        }

        private void open(SurfaceTexture tex, boolean advance) {
            if (!started || tex == null) return;
            File file = pick(getContext(), advance);
            if (file == null || !file.isFile()) {
                stop();
                return;
            }
            currentFile = file;
            releasePlayer();
            if (surface == null) surface = new Surface(tex);
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            try {
                mp.setDataSource(file.getAbsolutePath());
                mp.setSurface(surface);
                mp.setVolume(0f, 0f);
                mp.setLooping(true);
                mp.setOnVideoSizeChangedListener((p, vw, vh) -> {
                    videoW = vw;
                    videoH = vh;
                    applyCrop();
                });
                mp.setOnInfoListener((p, what, extra) -> {
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        animate().alpha(1f).setDuration(420).start();
                    }
                    return false;
                });
                mp.setOnPreparedListener(p -> {
                    if (p != player || !started) return;
                    try {
                        videoW = p.getVideoWidth();
                        videoH = p.getVideoHeight();
                        applyCrop();
                        p.start();
                        animate().alpha(1f).setDuration(420).start();
                        scheduleRotate();
                    } catch (RuntimeException e) {
                        AppLog.w("live video start failed: " + e.getMessage());
                        releasePlayer();
                    }
                });
                mp.setOnErrorListener((p, what, extra) -> {
                    AppLog.w("live video error " + what + "/" + extra + " for " + file.getName());
                    releasePlayer();
                    setAlpha(0f);
                    return true;
                });
                mp.prepareAsync();
            } catch (Exception e) {
                AppLog.w("live video open failed: " + e.getMessage());
                releasePlayer();
            }
        }

        private void scheduleRotate() {
            handler.removeCallbacks(rotateTask);
            if ("auto".equals(Prefs.liveVideo()) && files(getContext()).size() > 1) {
                handler.postDelayed(rotateTask, ROTATE_MS);
            }
        }

        private void rotateNext() {
            if (!started || !isAvailable()) return;
            animate().alpha(0f).setDuration(350).withEndAction(() -> {
                if (started && isAvailable()) open(getSurfaceTexture(), true);
            }).start();
        }

        private void releasePlayer() {
            handler.removeCallbacks(rotateTask);
            MediaPlayer mp = player;
            player = null;
            if (mp == null) return;
            try { mp.setSurface(null); } catch (RuntimeException ignored) {}
            try { mp.reset(); } catch (RuntimeException ignored) {}
            try { mp.release(); } catch (RuntimeException ignored) {}
        }

        private void applyCrop() {
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0 || videoW <= 0 || videoH <= 0) return;
            float sx = vw / (float) videoW, sy = vh / (float) videoH;
            float scale = Math.max(sx, sy);
            float dx = (vw - videoW * scale) * 0.5f;
            float dy = (vh - videoH * scale) * 0.5f;
            Matrix m = new Matrix();
            m.setScale(videoW * scale / vw, videoH * scale / vh);
            m.postTranslate(dx, dy);
            setTransform(m);
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture tex, int w, int h) {
            if (started) open(tex, currentFile == null);
        }

        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture tex, int w, int h) {
            applyCrop();
        }

        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture tex) {
            stop();
            return true;
        }

        @Override public void onSurfaceTextureUpdated(SurfaceTexture tex) {}
    }
}
