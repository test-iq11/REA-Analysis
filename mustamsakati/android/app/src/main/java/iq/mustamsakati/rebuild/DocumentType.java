package iq.mustamsakati.rebuild;

import java.util.Arrays;
import java.util.List;

record DocumentType(String label, int mark, boolean twoSides, boolean card) {
    private static final DocumentType LEGACY_FAMILY = new DocumentType("بطاقة فرد من العائلة", 9, true, true);
    private static final DocumentType OFFICIAL = new DocumentType("عقد أو مستند رسمي", 8, false, false);
    static final List<DocumentType> OPTIONS = List.of(
            new DocumentType("البطاقة الوطنية", 0, true, true),
            new DocumentType("بطاقة السكن", 1, true, true),
            new DocumentType("جواز السفر", 2, false, false),
            new DocumentType("البطاقة التموينية", 3, false, false),
            new DocumentType("الباج الوظيفي", 4, true, true),
            new DocumentType("البطاقة البنكية", 5, true, true),
            new DocumentType("سنوية السيارة", 6, true, true),
            new DocumentType("إجازة السوق", 7, true, true),
            OFFICIAL);

    static DocumentType forLabel(String label) {
        if (LEGACY_FAMILY.label.equals(label)) return LEGACY_FAMILY;
        return OPTIONS.stream().filter(type -> type.label.equals(label)).findFirst()
                .orElse(new DocumentType(label, 8, false, false));
    }

    static String[] labels(String existing) {
        String[] labels = OPTIONS.stream().map(DocumentType::label).toArray(String[]::new);
        if (existing == null || Arrays.asList(labels).contains(existing)) return labels;
        String[] withLegacy = Arrays.copyOf(labels, labels.length + 1);
        withLegacy[labels.length] = existing;
        return withLegacy;
    }

    boolean fullPage() { return OFFICIAL.label.equals(label); }

    String captureTitle(int page) {
        if (twoSides && page < 2) return label + (page == 0 ? " — الوجه الأمامي" : " — الوجه الخلفي");
        return page == 0 ? label : label + " — صفحة " + (page + 1);
    }
}
