package iq.mustamsakati.rebuild;

import java.util.Arrays;
import java.util.List;

record DocumentType(String label, int mark, boolean twoSides, boolean card, boolean family) {
    static final List<DocumentType> OPTIONS = List.of(
            new DocumentType("البطاقة الوطنية", 0, true, true, false),
            new DocumentType("بطاقة السكن", 1, true, true, false),
            new DocumentType("جواز السفر", 2, false, false, false),
            new DocumentType("البطاقة التموينية", 3, false, false, false),
            new DocumentType("الباج الوظيفي", 4, true, true, false),
            new DocumentType("البطاقة البنكية", 5, true, true, false),
            new DocumentType("سنوية السيارة", 6, true, true, false),
            new DocumentType("إجازة السوق", 7, true, true, false),
            new DocumentType("عقد أو مستند رسمي", 8, false, false, false),
            new DocumentType("بطاقة فرد من العائلة", 9, true, true, true));

    static DocumentType forLabel(String label) {
        return OPTIONS.stream().filter(type -> type.label.equals(label)).findFirst()
                .orElse(new DocumentType(label, 8, false, false, false));
    }

    static String[] labels(String existing) {
        String[] labels = OPTIONS.stream().map(DocumentType::label).toArray(String[]::new);
        if (existing == null || Arrays.asList(labels).contains(existing)) return labels;
        String[] withLegacy = Arrays.copyOf(labels, labels.length + 1);
        withLegacy[labels.length] = existing;
        return withLegacy;
    }

    String captureTitle(int page) {
        if (twoSides && page < 2) return label + (page == 0 ? " — الوجه الأمامي" : " — الوجه الخلفي");
        return page == 0 ? label : label + " — صفحة " + (page + 1);
    }
}
