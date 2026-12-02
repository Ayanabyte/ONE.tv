package one.tv;

import java.net.URI;

/* JADX INFO: loaded from: classes.dex */
final class RtveScalePolicy {
    RtveScalePolicy() {
    }

    /* JADX WARN: Code duplicated, block: B:20:0x0052 A[Catch: Exception -> 0x0066, TryCatch #0 {Exception -> 0x0066, blocks: (B:3:0x0003, B:5:0x0012, B:7:0x001e, B:9:0x002a, B:11:0x0030, B:13:0x0037, B:15:0x0041, B:18:0x004a, B:20:0x0052, B:22:0x0058), top: B:28:0x0003 }] */
    /* JADX WARN: Code duplicated, block: B:22:0x0058 A[Catch: Exception -> 0x0066, TRY_LEAVE, TryCatch #0 {Exception -> 0x0066, blocks: (B:3:0x0003, B:5:0x0012, B:7:0x001e, B:9:0x002a, B:11:0x0030, B:13:0x0037, B:15:0x0041, B:18:0x004a, B:20:0x0052, B:22:0x0058), top: B:28:0x0003 }] */
    static boolean isPlay(String str) {
        try {
            URI uri = new URI(str);
            if (("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && "www.rtve.es".equals(uri.getHost()) && uri.getRawUserInfo() == null) {
                if (uri.getPort() != -1) {
                    if ("http".equals(uri.getScheme())) {
                        if (uri.getPort() == 80) {
                            if (uri.getPath() == null) {
                            }
                        }
                    } else if (uri.getPort() == 443) {
                        if (uri.getPath() == null) {
                        }
                    }
                } else if (uri.getPath() == null && uri.getPath().startsWith("/hbbtv/redbutton/play/hbbtv/app/")) {
                    return true;
                }
            }
        } catch (Exception unused) {
        }
        return false;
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
