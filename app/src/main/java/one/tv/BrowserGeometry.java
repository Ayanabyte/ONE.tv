package one.tv;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

/* JADX INFO: loaded from: classes.dex */
final class BrowserGeometry {
    private static final Set<String> notes = new HashSet();
    private static final WeakHashMap<View, Integer> configured = new WeakHashMap<>();

    BrowserGeometry() {
    }

    private static Object field(Object obj, String str) throws Exception {
        Field declaredField = obj.getClass().getDeclaredField(str);
        declaredField.setAccessible(true);
        return declaredField.get(obj);
    }

    private static void note(Activity activity, String str) {
        Set<String> set = notes;
        if (set.size() > 80) {
            set.clear();
        }
        if (set.add(str)) {
            Report.add(activity, "ESCALA 1.45: " + str);
        }
    }

    private static void setField(Object obj, String str, int i) throws Exception {
        Field declaredField = obj.getClass().getDeclaredField(str);
        declaredField.setAccessible(true);
        declaredField.setInt(obj, i);
    }

    static void prepare(Activity activity) {
        try {
            View view = (View) field(activity, "browserRoot");
            int width = view.getWidth();
            int height = view.getHeight();
            if (!valid(width, height)) {
                note(activity, "Contenedor no preparado antes de carga; ajuste al crear la vista");
                return;
            }
            Object objField = field(activity, "browser");
            Object objInvoke = objField.getClass().getMethod("getCommonWebView", String.class).invoke(objField, "hbbtv_tbrowser");
            setField(objInvoke, "mDefaultWidth", width);
            setField(objInvoke, "mDefaultHeight", height);
            setField(objInvoke, "mFrameParamsGravity", 51);
            if (field(objInvoke, "mWebView") == null) {
                Method declaredMethod = objInvoke.getClass().getDeclaredMethod("initWebView", null);
                declaredMethod.setAccessible(true);
                declaredMethod.invoke(objInvoke, null);
            }
            apply(activity, true);
        } catch (Throwable th) {
            note(activity, "Preparacion del lienzo: " + Report.error(th));
        }
    }

    private static boolean valid(int i, int i2) {
        return i >= 640 && i2 >= 360 && i <= 7680 && i2 <= 4320 && Math.abs((((float) i) / ((float) i2)) - 1.7777778f) < 0.05f;
    }

    static int zoom(int i) {
        return Math.round((i * 100.0f) / 1280.0f);
    }

    static void start(Activity activity) {
        try {
            View view = (View) field(activity, "browserRoot");
            Watcher watcher = new Watcher(activity, view);
            view.getViewTreeObserver().addOnGlobalLayoutListener(watcher);
            view.post(watcher);
        } catch (Throwable th) {
            note(activity, "Inicio: " + Report.error(th));
        }
    }

    static void inspect(Activity activity) {
        apply(activity, true);
    }

    static float[] fit(int i, int i2, int i3, int i4) {
        if (i > 0 && i2 > 0 && i3 > 0 && i4 > 0) {
            float f = i3;
            float f2 = i;
            float f3 = i4;
            float f4 = i2;
            float fMin = Math.min(f / f2, f3 / f4);
            if (fMin >= 0.25f && fMin <= 6.0f) {
                return new float[]{fMin, (f - (f2 * fMin)) / 2.0f, (f3 - (f4 * fMin)) / 2.0f};
            }
        }
        return null;
    }

    /* JADX INFO: Access modifiers changed from: private */
    /* JADX WARN: Code duplicated, block: B:67:0x0229 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:69:0x022d A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:71:0x0231 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:73:0x0235 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:75:0x0239 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:77:0x023d A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:79:0x0241 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:81:0x0249 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:83:0x0251 A[Catch: all -> 0x0353, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:85:0x0259 A[Catch: all -> 0x0353, TRY_LEAVE, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:88:0x0261  */
    /* JADX WARN: Code duplicated, block: B:91:0x026b A[Catch: all -> 0x0353, TRY_ENTER, TryCatch #0 {all -> 0x0353, blocks: (B:7:0x0010, B:11:0x0026, B:14:0x0030, B:17:0x004e, B:19:0x0058, B:21:0x005e, B:23:0x0066, B:25:0x006c, B:27:0x0074, B:29:0x007a, B:32:0x0085, B:34:0x00a2, B:36:0x00c5, B:48:0x0176, B:50:0x0182, B:64:0x01fe, B:65:0x0213, B:67:0x0229, B:69:0x022d, B:71:0x0231, B:73:0x0235, B:75:0x0239, B:77:0x023d, B:79:0x0241, B:81:0x0249, B:83:0x0251, B:85:0x0259, B:91:0x026b, B:94:0x02d2, B:96:0x02ed, B:40:0x00d4, B:44:0x014e, B:55:0x018f, B:57:0x01aa, B:61:0x01d6), top: B:102:0x0010, inners: #2 }] */
    /* JADX WARN: Instruction removed from duplicated block: B:91:0x026b, please report this as an issue */
    /* JADX WARN: Multi-variable type inference failed */
    /* JADX WARN: Type inference failed for: r12v16 */
    /* JADX WARN: Type inference failed for: r12v17 */
    /* JADX WARN: Type inference failed for: r12v18 */
    /* JADX WARN: Type inference failed for: r12v19 */
    /* JADX WARN: Type inference failed for: r12v20 */
    /* JADX WARN: Type inference failed for: r12v21 */
    /* JADX WARN: Type inference failed for: r12v22 */
    /* JADX WARN: Type inference failed for: r12v23 */
    /* JADX WARN: Type inference failed for: r12v24 */
    /* JADX WARN: Type inference failed for: r12v25 */
    /* JADX WARN: Type inference failed for: r12v26 */
    /* JADX WARN: Type inference failed for: r12v4 */
    /* JADX WARN: Type inference failed for: r12v6 */
    public static void apply(Activity activity, boolean z) {
        Object objField;
        Object objInvoke;
        int i;
        boolean z2;
        boolean z3;
        boolean z4 = true;
        boolean z5 = true;
        int r12 = 1;
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        try {
            View view = (View) field(activity, "browserRoot");
            int width = view.getWidth();
            int height = view.getHeight();
            if (width > 0 && height > 0 && (objField = field(activity, "browser")) != null && (objInvoke = objField.getClass().getMethod("getCommonWebView", String.class).invoke(objField, "hbbtv_tbrowser")) != null) {
                Object objField2 = field(objInvoke, "mWebView");
                if (!(objField2 instanceof View)) {
                    note(activity, "Renderer no es View; sin cambios");
                    return;
                }
                View view2 = (View) objField2;
                if (view2.getParent() != view) {
                    note(activity, "Padre distinto del contenedor esperado; sin cambios");
                    return;
                }
                ViewGroup.LayoutParams layoutParams = view2.getLayoutParams();
                if (!(layoutParams instanceof FrameLayout.LayoutParams)) {
                    note(activity, "Layout distinto de FrameLayout; sin cambios");
                    return;
                }
                FrameLayout.LayoutParams layoutParams2 = (FrameLayout.LayoutParams) layoutParams;
                if (!valid(width, height)) {
                    note(activity, "Contenedor inesperado=" + width + "x" + height + "; sin ajuste fisico");
                    return;
                }
                boolean zIsPlay = RtveScalePolicy.isPlay((String) view2.getClass().getMethod("getUrl", null).invoke(view2, null));
                int iPercent = RtveScalePolicy.percent(width, zIsPlay);
                WeakHashMap<View, Integer> weakHashMap = configured;
                Integer num = weakHashMap.get(view2);
                if (num == null || num.intValue() != iPercent) {
                    Object objInvoke2 = view2.getClass().getMethod("getSettings", null).invoke(view2, null);
                    i = 0;
                    Method method = objInvoke2.getClass().getMethod("setUseWideViewPort", Boolean.TYPE);
                    z2 = true;
                    Method method2 = objInvoke2.getClass().getMethod("setLoadWithOverviewMode", Boolean.TYPE);
                    z3 = zIsPlay;
                    Method method3 = view2.getClass().getMethod("setInitialScale", Integer.TYPE);
                    method.invoke(objInvoke2, true);
                    method2.invoke(objInvoke2, false);
                    method3.invoke(view2, Integer.valueOf(iPercent));
                    weakHashMap.put(view2, Integer.valueOf(iPercent));
                    StringBuilder sb = new StringBuilder("Perfil=");
                    sb.append(z3 ? "RTVE Play 1920x1080" : "HbbTV 1280x720");
                    sb.append("; zoom inicial=");
                    sb.append(iPercent);
                    sb.append("%; superficie objetivo=");
                    sb.append(width);
                    sb.append("x");
                    sb.append(height);
                    note(activity, sb.toString());
                } else {
                    z3 = zIsPlay;
                    i = 0;
                    z2 = true;
                }
                try {
                    try {
                        if (!z3) {
                            if (num != null) {
                                int iIntValue = num.intValue();
                                boolean z6 = z2;
                                int iPercent2 = RtveScalePolicy.percent(width, z6);
                                z5 = z6;
                                if (iIntValue == iPercent2) {
                                    z4 = z6;
                                    z5 = z6;
                                    if (num.intValue() != iPercent) {
                                    }
                                }
                            } else {
                                z5 = z2;
                            }
                            setField(objInvoke, "mDefaultWidth", width);
                            setField(objInvoke, "mDefaultHeight", height);
                            setField(objInvoke, "mFrameParamsGravity", 51);
                            r12 = z5 ? 1 : 0;
                            if (layoutParams2.width == width) {
                                r12 = z5 ? 1 : 0;
                                if (layoutParams2.height == height) {
                                    r12 = z5 ? 1 : 0;
                                    if (layoutParams2.gravity == 51) {
                                        r12 = z5 ? 1 : 0;
                                        if (layoutParams2.leftMargin == 0) {
                                            r12 = z5 ? 1 : 0;
                                            if (layoutParams2.topMargin == 0) {
                                                r12 = z5 ? 1 : 0;
                                                if (layoutParams2.rightMargin == 0) {
                                                    r12 = z5 ? 1 : 0;
                                                    if (layoutParams2.bottomMargin == 0) {
                                                        r12 = z5 ? 1 : 0;
                                                        if (view2.getScaleX() == 1.0f) {
                                                            r12 = z5 ? 1 : 0;
                                                            if (view2.getScaleY() == 1.0f) {
                                                                r12 = z5 ? 1 : 0;
                                                                if (view2.getTranslationX() == 0.0f) {
                                                                    r12 = z5 ? 1 : 0;
                                                                    if (view2.getTranslationY() == 0.0f) {
                                                                        r12 = i;
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (r12 != 0) {
                                note(activity, "ANTES vista=" + view2.getWidth() + "x" + view2.getHeight() + "; layout=" + layoutParams2.width + "x" + layoutParams2.height + "; transformacion=" + view2.getScaleX() + "," + view2.getScaleY());
                                layoutParams2.width = width;
                                layoutParams2.height = height;
                                layoutParams2.gravity = 51;
                                int i2 = i;
                                layoutParams2.setMargins(i2, i2, i2, i2);
                                view2.setLayoutParams(layoutParams2);
                                view2.setPivotX(0.0f);
                                view2.setPivotY(0.0f);
                                view2.setScaleX(1.0f);
                                view2.setScaleY(1.0f);
                                view2.setTranslationX(0.0f);
                                view2.setTranslationY(0.0f);
                            }
                            if (r12 == 0 || z) {
                                Rect rect = new Rect();
                                view2.getGlobalVisibleRect(rect);
                                String strValueOf = "no disponible";
                                strValueOf = String.valueOf(view2.getClass().getMethod("getScale", null).invoke(view2, null));
                                note(activity, "FISICO contenedor=" + width + "x" + height + "; vista=" + view2.getWidth() + "x" + view2.getHeight() + "; layout=" + layoutParams2.width + "x" + layoutParams2.height + "; transformacion=" + view2.getScaleX() + "," + view2.getScaleY() + "; zoom pagina=" + strValueOf + "; visible=" + rect.toShortString());
                            }
                            return;
                        }
                        z4 = z2;
                        float fFloatValue = ((Number) view2.getClass().getMethod("getScale", null).invoke(view2, null)).floatValue();
                        float fFactor = RtveScalePolicy.factor(fFloatValue, iPercent);
                        z5 = z4;
                        if (fFactor != 1.0f) {
                            view2.getClass().getMethod("zoomBy", Float.TYPE).invoke(view2, Float.valueOf(fFactor));
                            view2.invalidate();
                            StringBuilder sb2 = new StringBuilder("Ajuste de pagina=");
                            sb2.append(z3 ? "RTVE Play" : "salida de RTVE Play");
                            sb2.append("; escala anterior=");
                            sb2.append(fFloatValue);
                            sb2.append("; objetivo=");
                            sb2.append(iPercent / 100.0f);
                            sb2.append("; factor=");
                            sb2.append(fFactor);
                            note(activity, sb2.toString());
                            z5 = z4;
                        }
                    } catch (Throwable th) {
                        note(activity, "Zoom de pagina no disponible: " + Report.error(th));
                        z5 = z4;
                    }
                    String strValueOf = String.valueOf(view2.getClass().getMethod("getScale", null).invoke(view2, null));
                } catch (Throwable unused) {
                }
                setField(objInvoke, "mDefaultWidth", width);
                setField(objInvoke, "mDefaultHeight", height);
                setField(objInvoke, "mFrameParamsGravity", 51);
                r12 = z5 ? 1 : 0;
                if (layoutParams2.width == width) {
                    r12 = z5 ? 1 : 0;
                    if (layoutParams2.height == height) {
                        r12 = z5 ? 1 : 0;
                        if (layoutParams2.gravity == 51) {
                            r12 = z5 ? 1 : 0;
                            if (layoutParams2.leftMargin == 0) {
                                r12 = z5 ? 1 : 0;
                                if (layoutParams2.topMargin == 0) {
                                    r12 = z5 ? 1 : 0;
                                    if (layoutParams2.rightMargin == 0) {
                                        r12 = z5 ? 1 : 0;
                                        if (layoutParams2.bottomMargin == 0) {
                                            r12 = z5 ? 1 : 0;
                                            if (view2.getScaleX() == 1.0f) {
                                                r12 = z5 ? 1 : 0;
                                                if (view2.getScaleY() == 1.0f) {
                                                    r12 = z5 ? 1 : 0;
                                                    if (view2.getTranslationX() == 0.0f) {
                                                        r12 = z5 ? 1 : 0;
                                                        if (view2.getTranslationY() == 0.0f) {
                                                            r12 = i;
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (r12 != 0) {
                    note(activity, "ANTES vista=" + view2.getWidth() + "x" + view2.getHeight() + "; layout=" + layoutParams2.width + "x" + layoutParams2.height + "; transformacion=" + view2.getScaleX() + "," + view2.getScaleY());
                    layoutParams2.width = width;
                    layoutParams2.height = height;
                    layoutParams2.gravity = 51;
                    int i3 = i;
                    layoutParams2.setMargins(i3, i3, i3, i3);
                    view2.setLayoutParams(layoutParams2);
                    view2.setPivotX(0.0f);
                    view2.setPivotY(0.0f);
                    view2.setScaleX(1.0f);
                    view2.setScaleY(1.0f);
                    view2.setTranslationX(0.0f);
                    view2.setTranslationY(0.0f);
                }
                if (r12 == 0) {
                }
                Rect rect2 = new Rect();
                view2.getGlobalVisibleRect(rect2);
                String strValueOf2 = "no disponible";
                note(activity, "FISICO contenedor=" + width + "x" + height + "; vista=" + view2.getWidth() + "x" + view2.getHeight() + "; layout=" + layoutParams2.width + "x" + layoutParams2.height + "; transformacion=" + view2.getScaleX() + "," + view2.getScaleY() + "; zoom pagina=" + strValueOf2 + "; visible=" + rect2.toShortString());
            }
        } catch (Throwable th2) {
            note(activity, "Lectura/ajuste: " + Report.error(th2));
        }
    }

    private static final class Watcher implements Runnable, ViewTreeObserver.OnGlobalLayoutListener {
        private final WeakReference<Activity> activity;
        private final WeakReference<View> root;

        Watcher(Activity activity, View view) {
            this.activity = new WeakReference<>(activity);
            this.root = new WeakReference<>(view);
        }

        @Override // android.view.ViewTreeObserver.OnGlobalLayoutListener
        public void onGlobalLayout() {
            Activity activity = this.activity.get();
            if (activity != null) {
                BrowserGeometry.apply(activity, false);
            }
        }

        @Override // java.lang.Runnable
        public void run() {
            Activity activity = this.activity.get();
            View view = this.root.get();
            if (activity == null || view == null || activity.isFinishing() || activity.isDestroyed()) {
                if (view == null || !view.getViewTreeObserver().isAlive()) {
                    return;
                }
                view.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                return;
            }
            if (view.isShown()) {
                BrowserGeometry.apply(activity, false);
            }
            view.postDelayed(this, 1000L);
        }
    }
}
