package iq.mustamsakati.rebuild;

import android.content.Context;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class UiLanguage {
    private static Map<String, String> english;
    private UiLanguage() {}

    static boolean isEnglish(Context context) {
        return context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE).getString("language", "ar").equals("en");
    }

    static String text(Context context, String value) {
        return isEnglish(context) ? english(context, value) : value;
    }

    static String english(Context context, String value) {
        if (value == null) return null;
        Map<String, String> dictionary = dictionary(context);
        String exact = dictionary.get(value);
        if (exact != null) return exact;
        if (value.startsWith("✓ ")) return "✓ " + english(context, value.substring(2));
        int separator = value.indexOf(" — ");
        if (separator > 0) {
            return english(context, value.substring(0, separator)) + " — " + english(context, value.substring(separator + 3));
        }
        int bracket = value.indexOf(" (الوجه");
        if (bracket > 0 && value.endsWith(")")) {
            return english(context, value.substring(0, bracket)) + " (" + english(context, value.substring(bracket + 2, value.length() - 1)) + ")";
        }
        int dot = value.indexOf(" · ");
        if (dot > 0) {
            String left = value.substring(0, dot), right = value.substring(dot + 3);
            if (left.endsWith(" محفوظة")) left = left.replace(" محفوظة", " saved");
            return english(context, left) + " · " + english(context, right);
        }
        for (String prefix : new String[]{"خيارات ", "إدراج ", "عرض الصفحة ", "عرض ", "صورة الصفحة ", "صفحة ", "الأفراد  ", "خيارات المستند "}) {
            if (value.startsWith(prefix) && dictionary.containsKey(prefix)) {
                return dictionary.get(prefix) + english(context, value.substring(prefix.length()).replace(" في PDF", " in PDF").replace(" من ", " of "));
            }
        }
        return value;
    }

    private static synchronized Map<String, String> dictionary(Context context) {
        if (english != null) return english;
        Map<String, String> phrases = new HashMap<>();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(context.getAssets().open("ui-en.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null; ) {
                int tab = line.indexOf('\t');
                if (tab > 0) phrases.put(line.substring(0, tab), line.substring(tab + 1));
            }
        } catch (IOException error) {
            android.util.Log.e("Mustamsakati", "Cannot load language strings", error);
        }
        english = Map.copyOf(phrases);
        return english;
    }
}
