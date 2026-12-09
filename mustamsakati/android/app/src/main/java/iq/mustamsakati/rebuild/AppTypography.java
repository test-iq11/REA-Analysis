package iq.mustamsakati.rebuild;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import java.util.EnumMap;
import java.util.Locale;

final class AppTypography {
    enum Family {
        TAJAWAL("تجوال", "Tajawal", false),
        CAIRO("القاهرة", "Cairo", true),
        ALMARAI("المراعي", "Almarai", false),
        IBM("آي بي إم بلكس العربي", "IBM Plex Sans Arabic", false),
        NOTOSANSARABIC("نوتو سانس العربي", "Noto Sans Arabic", true),
        NOTOKUFIARABIC("نوتو كوفي العربي", "Noto Kufi Arabic", true),
        NOTONASKHARABIC("نوتو نسخ العربي", "Noto Naskh Arabic", true),
        AMIRI("أميري", "Amiri", false),
        CHANGA("شانغا", "Changa", true),
        ELMESSIRI("المسيري", "El Messiri", true);

        final String arabic;
        final String english;
        final boolean variable;

        Family(String arabic, String english, boolean variable) {
            this.arabic = arabic;
            this.english = english;
            this.variable = variable;
        }

        Typeface load(Context context, boolean bold) {
            String name = name().toLowerCase(Locale.ROOT);
            String file = this == IBM ? "IBMPlexSansArabic-" + (bold ? "SemiBold" : "Regular") + ".ttf"
                    : variable ? name + ".ttf" : name + (bold ? "-Bold.ttf" : "-Regular.ttf");
            int weight = bold ? (this == IBM ? 600 : 700) : 400;
            Typeface.Builder builder = new Typeface.Builder(context.getAssets(), "fonts/" + file)
                    .setWeight(weight).setFallback("sans-serif");
            if (variable) builder.setFontVariationSettings("'wght' " + weight);
            return builder.build();
        }
    }

    static final int MIN_SIZE = 85;
    static final int MAX_SIZE = 125;
    static final int SIZE_STEP = 5;
    private static final EnumMap<Family, Typeface[]> FACES = new EnumMap<>(Family.class);

    private AppTypography() {}

    static Family family(Context context) {
        String name = preferences(context).getString("font_family", Family.TAJAWAL.name());
        try { return Family.valueOf(name); }
        catch (IllegalArgumentException ignored) { return Family.TAJAWAL; }
    }

    static int size(Context context) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, preferences(context).getInt("font_size", 100)));
    }

    static void save(Context context, Family family, int size) {
        preferences(context).edit().putString("font_family", family.name()).putInt("font_size", size).apply();
    }

    static synchronized Typeface face(Context context, Family family, boolean bold) {
        Typeface[] fonts = FACES.computeIfAbsent(family, unused -> new Typeface[2]);
        int index = bold ? 1 : 0;
        if (fonts[index] == null) {
            Typeface loaded = family.load(context, bold);
            fonts[index] = loaded == null ? Typeface.defaultFromStyle(bold ? Typeface.BOLD : Typeface.NORMAL) : loaded;
        }
        return fonts[index];
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE);
    }
}
