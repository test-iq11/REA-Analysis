package iq.mustamsakati.rebuild;

enum AppearanceAccent {
    OLIVE("olive", "أخضر زيتي", 0xFF202B1D, 0xFFC4E8A6, 0xFFE5F0DA, 0xFF365434),
    BURGUNDY("burgundy", "عنّابي", 0xFF302328, 0xFFE8B7BF, 0xFFF4D7DB, 0xFF73363E),
    BLUE("blue", "أزرق", 0xFF1C293B, 0xFF9FC8FF, 0xFFD8E9FC, 0xFF27497A),
    VIOLET("violet", "بنفسجي", 0xFF2A2238, 0xFFD3B8F6, 0xFFEDE0F8, 0xFF57407A),
    TEAL("teal", "تركوازي", 0xFF172D2A, 0xFF8FDBCB, 0xFFCDF1EA, 0xFF1C6155),
    AMBER("amber", "كهرماني", 0xFF302719, 0xFFFFCD84, 0xFFF8E7C8, 0xFF6C4714);

    final String key;
    final String label;
    final int darkFill;
    final int darkText;
    final int lightFill;
    final int lightText;

    AppearanceAccent(String key, String label, int darkFill, int darkText, int lightFill, int lightText) {
        this.key = key;
        this.label = label;
        this.darkFill = darkFill;
        this.darkText = darkText;
        this.lightFill = lightFill;
        this.lightText = lightText;
    }

    static AppearanceAccent fromPreference(String key, boolean wasBurgundy) {
        for (AppearanceAccent accent : values()) if (accent.key.equals(key)) return accent;
        return wasBurgundy ? BURGUNDY : OLIVE;
    }
}
