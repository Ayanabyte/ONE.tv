package one.tv.hbbtv;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Process;
import android.util.AtomicFile;
import android.util.Log;
import android.view.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.WeakHashMap;
import org.json.JSONObject;

public final class HbbTvLauncher {
    private static final String TAG = "OneTvHbb";
    private static final String TCL_TDT_PREFIX = "com.tcl.tvinput/.TDTVInputService/";
    private static final String TCL_HBBTV_JAR = "/product/framework/com.tcl.hbbtv.jar";
    private static final String PROBE_ACTIVITY = "tv.own.channelplus.lovestvprobe.ProbeActivity";
    private static final WeakHashMap<Activity, Integer> armed = new WeakHashMap<>();

    private HbbTvLauncher() {}

    public static void cancel(Activity activity) {
        armed.remove(activity);
    }

    public static final class ReturnedChannel {
        public final String input;
        public final long id;

        ReturnedChannel(String input, long id) {
            this.input = input;
            this.id = id;
        }
    }

    public static ReturnedChannel takeReturn(Activity activity) {
        AtomicFile file = new AtomicFile(new File(activity.getFilesDir(), "hbbtv-return.json"));
        if (!file.getBaseFile().exists()) return null;
        try {
            JSONObject result = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
            String input = result.getString("input");
            long id = result.getLong("id");
            if (id >= 0 && input.startsWith(TCL_TDT_PREFIX)) {
                return new ReturnedChannel(input, id);
            }
        } catch (Exception failure) {
            Log.w(TAG, "Return channel unavailable", failure);
        } finally {
            file.delete();
        }
        return null;
    }

    public static boolean isRuntimeProcess(Context context) {
        if (Build.VERSION.SDK_INT >= 28) {
            return "com.tcl.tv".equals(Application.getProcessName());
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null && manager.getRunningAppProcesses() != null) {
            for (ActivityManager.RunningAppProcessInfo process : manager.getRunningAppProcesses()) {
                if (process.pid == Process.myPid()) {
                    return "com.tcl.tv".equals(process.processName);
                }
            }
        }
        return false;
    }

    public static boolean supported(String input, long id, boolean process64, boolean runtimePresent) {
        return id >= 0
                && input != null
                && input.startsWith(TCL_TDT_PREFIX)
                && !process64
                && runtimePresent;
    }

    static boolean accepts(int key, String label) {
        if (key == KeyEvent.KEYCODE_PROG_BLUE || key == KeyEvent.KEYCODE_PROG_YELLOW) return true;
        if (key != KeyEvent.KEYCODE_PROG_RED || label == null) return false;
        String name = Normalizer.normalize(label, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", "")
                .replaceAll("(4k|uhd|fhd|hd|sd)$", "");
        return name.matches("(la1|la2|tve1|tve2|canal24horas|24horas|24h|clan|clantve|teledeporte|tdp)");
    }

    public static boolean handle(Activity activity, KeyEvent event, String input, long id, String label) {
        if (!accepts(event.getKeyCode(), label)
                || !supported(input, id, Process.is64Bit(), new File(TCL_HBBTV_JAR).isFile())) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) armed.put(activity, event.getKeyCode());
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_UP) return true;
        Integer key = armed.remove(activity);
        if (key == null || key != event.getKeyCode() || event.isCanceled() || !activity.hasWindowFocus()) {
            return true;
        }
        Intent intent = new Intent(activity, HbbTvEntryActivity.class);
        intent.setClassName(activity.getPackageName(), HbbTvEntryActivity.class.getName());
        intent.putExtra("input", input)
                .putExtra("id", id)
                .putExtra("label", label)
                .putExtra("initial_key", key);
        activity.startActivity(intent);
        return true;
    }

    static String probeActivityClassName() {
        return PROBE_ACTIVITY;
    }
}
