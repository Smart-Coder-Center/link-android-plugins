# Document Editor runtime

One optional Link capability, delivered as one signed ARM64 runtime package (current source version: 1.0.11).

## Included tools

- Image to Text: local Tesseract 5 OCR using Persian (fas) and English (eng) fast models.
- Document Scanner: Google Play services document scanner UI with automatic page detection, capture, crop, rotation and PDF/JPEG output.
- Document Editor: local rich-text editing with Estedad (Persian) and the APK-bundled DM Serif Display (English) fonts, text size, bold, italic, underline, strikethrough, text color, paragraph alignment, bullet/number prefixes, undo/redo, and local PDF/editable DOCX export that retains supported formatting. No additional fonts are bundled.
- Barcode & QR Reader: Google Code Scanner UI for common 1D/2D formats, including QR, EAN, UPC, Code 128, PDF417, Aztec and Data Matrix.

## Delivery

The package is built by `tools/build_document_editor_runtime.sh` and published by the shared manual universal-plugin workflow. It contains the signed plugin DEX, the ARM64 Tesseract JNI libraries, and the two pinned Tesseract language files. Google scanner models and UI are delivered by Google Play services when first needed; they are not bundled into the Link APK or plugin archive. The isolated plugin DEX also bundles the pinned ML Kit Common runtime and explicitly registers `CommonComponentRegistrar` inside the plugin's own class loader before either scanner is created, because the host app's ML Kit initialization provider cannot initialize classes loaded by the plugin's separate class loader. For document scanning, the plugin passes the returned `IntentSender` to Link's host Activity, which launches it through `ActivityResultLauncher` and forwards the result back to the plugin.

PDF export renders rich HTML into styled Android text layouts; DOCX export writes WordprocessingML runs and paragraph properties for supported formatting. The host passes the existing Estedad Typeface to the isolated runtime, while DM Serif Display is loaded from the existing host APK asset. The plugin does not ship or download additional fonts.

The source model files are pinned to the immutable `tessdata_fast` commit `87416418657359cb625c412a48b6e1d6d41c29bd`.

## Platform note

The Google document and code scanner interfaces require compatible Google Play services. The OCR and PDF/DOCX processing are local. Direct native-runtime delivery is supported only by Link builds that explicitly permit signed runtime installation; Play-distributed builds must use the approved Play delivery path.
