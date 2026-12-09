#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
platform=${sdk:?Set ANDROID_SDK_ROOT}/platforms/android-36/android.jar
source_dir=$project/app/src/main/java/iq/mustamsakati/rebuild
out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -classpath "$platform" -d "$out" \
    "$source_dir/CardSize.java" "$source_dir/DocumentType.java" "$source_dir/Geometry.java" "$source_dir/DocumentDetector.java" "$source_dir/CameraQuality.java" "$source_dir/PdfExport.java" \
    "$source_dir/ScanProcessing.java" "$source_dir/PageEdit.java" "$source_dir/BorderLines.java" "$source_dir/CaptureLook.java" \
    "$source_dir/ArchiveStore.java" "$source_dir/PdfPassword.java" "$source_dir/BackupCipher.java" \
    "$source_dir/BackupArchive.java" "$project/tests/ScannerChecks.java" "$project/tests/BackupChecks.java"
java -cp "$out:$platform" iq.mustamsakati.rebuild.ScannerChecks "$out/pdf"
java -cp "$out:$platform" iq.mustamsakati.rebuild.BackupChecks
if command -v pdfinfo >/dev/null && command -v pdfimages >/dev/null; then
    LC_ALL=C pdfinfo "$out/pdf/A4.pdf" | rg 'Pages:\s+3$'
    LC_ALL=C pdfinfo "$out/pdf/CARD.pdf" | rg 'Pages:\s+2$'
    LC_ALL=C pdfinfo "$out/pdf/CARD.pdf" | rg 'Page size:\s+595\.276 x 841\.89 pts'
    LC_ALL=C pdfimages -list "$out/pdf/CARD.pdf" | awk 'NR > 2 { count++; if ($3 != "image" || $4 != 856 || $5 != 540) invalid=1 } END { exit (count != 10 || invalid) }'
    LC_ALL=C pdfinfo "$out/pdf/MIXED.pdf" | rg 'Pages:\s+2$'
    LC_ALL=C pdfimages -list "$out/pdf/MIXED.pdf" | awk 'NR > 2 { count[$1]++ } END { exit (count[1] != 4 || count[2] != 1) }'
    if pdfinfo "$out/pdf/PROTECTED.pdf" >/dev/null 2>&1; then exit 1; fi
    LC_ALL=C pdfinfo -upw fixture-secret-91 "$out/pdf/PROTECTED.pdf" | rg 'Encrypted:.*yes.*AES-256'
    LC_ALL=C pdfimages -upw fixture-secret-91 -list "$out/pdf/PROTECTED.pdf" | awk 'NR > 2 { count++ } END { exit (count != 2) }'
    printf 'PDF checks passed\n'
fi
