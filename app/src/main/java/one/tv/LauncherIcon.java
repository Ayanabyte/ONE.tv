package one.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

enum LauncherIcon {
    CLASSIC("O! clásico", "one.tv.LauncherClassic", R.drawable.one_icon, R.drawable.one_banner),
    COLOR("One TV a color", "one.tv.LauncherColor", R.drawable.one_color_icon, R.drawable.one_color_banner),
    MINIMAL("One TV minimalista", "one.tv.LauncherMinimal", R.drawable.one_minimal_icon, R.drawable.one_minimal_banner),
    YELLOW("One Entertainment amarillo", "one.tv.LauncherYellow", R.drawable.one_yellow_icon, R.drawable.one_yellow_banner);

    final String label;
    final int drawable;
    final int banner;
    private final String alias;

    LauncherIcon(String label, String alias, int drawable, int banner) {
        this.label = label;
        this.alias = alias;
        this.drawable = drawable;
        this.banner = banner;
    }

    private ComponentName component(Context context) {
        return new ComponentName(context.getPackageName(), alias);
    }

    static LauncherIcon current(Context context) {
        PackageManager manager = context.getPackageManager();
        for (LauncherIcon icon : values()) {
            if (manager.getComponentEnabledSetting(icon.component(context))
                    == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return icon;
        }
        return CLASSIC;
    }

    void select(Context context) {
        LauncherIcon previous = current(context);
        if (previous == this) return;
        PackageManager manager = context.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            selectAtomically(context, manager);
        } else {
            // Android 11 updates components individually. Enable the new entry before hiding the old one.
            update(context, manager, PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
            try {
                previous.update(context, manager, PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
            } catch (RuntimeException failure) {
                try {
                    update(context, manager, PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
                } catch (RuntimeException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    private void update(Context context, PackageManager manager, int state) {
        manager.setComponentEnabledSetting(component(context), state, PackageManager.DONT_KILL_APP);
    }

    private void selectAtomically(Context context, PackageManager manager) {
        List<PackageManager.ComponentEnabledSetting> settings = new ArrayList<>();
        for (LauncherIcon icon : values()) {
            int state = icon == this ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            settings.add(new PackageManager.ComponentEnabledSetting(
                    icon.component(context), state, PackageManager.DONT_KILL_APP));
        }
        manager.setComponentEnabledSettings(settings);
    }
}
