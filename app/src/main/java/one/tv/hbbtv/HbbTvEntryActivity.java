package one.tv.hbbtv;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.TextView;
import java.io.File;
import one.tv.R;

public final class HbbTvEntryActivity extends Activity {
    private static final String TAG = "OneTvHbb";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean launched;
    private boolean covered;
    private long returnStarted;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText(R.string.hbbtv_loading);
        status.setTextColor(0xffffffff);
        status.setBackgroundColor(0xff000000);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(22);
        setContentView(status);
        launched = state != null && state.getBoolean("launched");
        if (!launched) handler.postDelayed(this::open, 400);
    }

    private void open() {
        if (isFinishing() || isDestroyed()) return;
        String input = getIntent().getStringExtra("input");
        long id = getIntent().getLongExtra("id", -1);
        if (!HbbTvLauncher.supported(
                input,
                id,
                Process.is64Bit(),
                new File("/product/framework/com.tcl.hbbtv.jar").isFile())) {
            finish();
            return;
        }
        Intent intent = new Intent();
        intent.setClassName(getPackageName(), HbbTvLauncher.probeActivityClassName());
        intent.putExtras(getIntent());
        intent.putExtra("integrated", true);
        intent.putExtra("group_auto", getIntent().getIntExtra("initial_key", 186) == 186);
        launched = true;
        try {
            startActivity(intent);
        } catch (RuntimeException failure) {
            Log.e(TAG, "Cannot start HbbTV", failure);
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (launched) covered = true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!launched) {
            handler.removeCallbacksAndMessages(null);
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (launched && (covered || !hasWindowFocus())) {
            returnStarted = SystemClock.elapsedRealtime();
            handler.postDelayed(this::awaitRelease, 250);
        }
    }

    private void awaitRelease() {
        if (isFinishing() || isDestroyed()) return;
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int runtimePid = -1;
        if (manager != null && manager.getRunningAppProcesses() != null) {
            for (ActivityManager.RunningAppProcessInfo process : manager.getRunningAppProcesses()) {
                if (process.uid == Process.myUid()
                        && process.pid != Process.myPid()
                        && "com.tcl.tv".equals(process.processName)) {
                    runtimePid = process.pid;
                }
            }
        }
        if (runtimePid < 0) {
            finish();
            return;
        }
        if (SystemClock.elapsedRealtime() - returnStarted < 4000) {
            handler.postDelayed(this::awaitRelease, 100);
            return;
        }
        Process.killProcess(runtimePid);
        handler.postDelayed(this::finish, 200);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("launched", launched);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) finish();
            return true;
        }
        return true;
    }
}
