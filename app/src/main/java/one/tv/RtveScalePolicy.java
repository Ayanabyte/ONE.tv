package one.tv;

import java.net.URI;

/* JADX INFO: loaded from: classes.dex */
final class RtveScalePolicy {
    RtveScalePolicy() {
    }

    // The launcher and the red-button bar use 720p. Play uses a Full HD layout.
    static int layoutWidth(String url, boolean la1) {
        if (url == null || url.isEmpty()) return la1 ? 1280 : 0;
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (la1 && "dvb".equalsIgnoreCase(scheme)) return 1280;
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return 0;
            String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null) return 0;
            host = host.toLowerCase(java.util.Locale.ROOT);
            if (!host.equals("rtve.es") && !host.endsWith(".rtve.es") && !la1) return 0;
            String path = uri.getPath();
            if (path != null && (path.contains("/redbutton/play/hbbtv/app/")
                    || path.endsWith("/redbutton/play/hbbtv/app"))) return 1920;
            return 1280;
        } catch (IllegalArgumentException ex) {
            return 0;
        }
    }

    static boolean isPlay(String url) {
        return url != null && layoutWidth(url, false) == 1920;
    }

    static int percent(int i, boolean z) {
        return Math.round((i * 100.0f) / (z ? 1920.0f : 1280.0f));
    }

    static float factor(float f, int i) {
        if (!Float.isNaN(f) && !Float.isInfinite(f) && f >= 0.25f && f <= 6.0f && i >= 25 && i <= 600) {
            float f2 = i / 100.0f;
            if (Math.abs(f - f2) < 0.035f) {
                return 1.0f;
            }
            float f3 = f2 / f;
            if (f3 >= 0.25f && f3 <= 4.0f) {
                return f3;
            }
        }
        return 1.0f;
    }
}
