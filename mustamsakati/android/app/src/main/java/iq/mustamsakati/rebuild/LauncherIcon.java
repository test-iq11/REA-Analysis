package iq.mustamsakati.rebuild;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

enum LauncherIcon {
    CROP("01", 1, "إطار البطاقة"),
    DOCUMENT("04", 4, "مستند وبطاقة"),
    ENHANCE("05", 5, "تحسين البطاقة"),
    PRINT("14", 14, "طباعة البطاقة"),
    PERSPECTIVE("18", 18, "ضبط المنظور");

    final String suffix;
    final int number;
    final String label;

    LauncherIcon(String suffix, int number, String label) {
        this.suffix = suffix;
        this.number = number;
        this.label = label;
    }

    private ComponentName component(Context context) {
        return new ComponentName(context, context.getPackageName() + ".Launcher" + suffix);
    }

    int tile(Context context) {
        return context.getResources().getIdentifier("launcher_" + suffix + "_tile",
                "drawable", context.getPackageName());
    }

    static LauncherIcon selected(Context context) {
        PackageManager packages = context.getPackageManager();
        for (LauncherIcon icon : values()) {
            if (packages.getComponentEnabledSetting(icon.component(context))
                    == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return icon;
        }
        return CROP;
    }

    void apply(Context context) {
        PackageManager packages = context.getPackageManager();
        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= 33) {
            List<PackageManager.ComponentEnabledSetting> settings = new ArrayList<>();
            for (LauncherIcon icon : values()) {
                settings.add(new PackageManager.ComponentEnabledSetting(icon.component(context),
                        icon == this ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags));
            }
            packages.setComponentEnabledSettings(settings);
            return;
        }
        // Enable the replacement first on Android 12L, which has no atomic batch API.
        packages.setComponentEnabledSetting(component(context), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
        for (LauncherIcon icon : values()) {
            if (icon != this) {
                packages.setComponentEnabledSetting(icon.component(context),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
            }
        }
    }
}
