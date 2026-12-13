package eu.siacs.link.plugins.document;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Html;
import android.text.Spanned;
import android.text.SpannableStringBuilder;
import android.text.Spannable;
import android.text.style.AlignmentSpan;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.text.style.MetricAffectingSpan;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Log;

import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Signed, optional Document Editor runtime. It owns OCR, scanner integrations and document export.
 * Link loads this class only after verifying the runtime signature and every payload hash.
 */
public final class DocumentEditorPlugin implements AutoCloseable {
    public interface Callback {
        void onSuccess(String value);
        void onFailure(String message);
        void onIntentSender(IntentSender intentSender);
    }

    private static final int REQUEST_DOCUMENT_SCAN = 0xD0C;
    private static final int MAX_IMAGE_DIMENSION = 3200;
    private final Context app;
    private final File packageDirectory;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TessBaseAPI ocr;
    private Callback pendingDocumentCallback;
    private boolean closed;

    private DocumentEditorPlugin(Context context, File directory) {
        app = context.getApplicationContext();
        packageDirectory = directory;
        File persian = new File(directory, "model/tessdata/fas.traineddata");
        File english = new File(directory, "model/tessdata/eng.traineddata");
        if (!persian.isFile() || !english.isFile()
                || persian.length() < 100_000L || english.length() < 1_000_000L) {
            throw new IllegalStateException("Persian and English OCR models are missing");
        }
    }

    public static DocumentEditorPlugin create(Context context, File packageDirectory) {
        if (context == null || packageDirectory == null || !packageDirectory.isDirectory()) {
            throw new IllegalArgumentException("A valid installed Document Editor package is required");
        }
        return new DocumentEditorPlugin(context, packageDirectory);
    }

    /** OCR for Persian and English, performed locally with the package's language models. */
    public void recognizeText(Uri imageUri, Callback callback) {
        if (imageUri == null) {
            fail(callback, "No image was selected.");
            return;
        }
        worker.execute(() -> {
            Bitmap bitmap = null;
            try {
                ensureOpen();
                bitmap = decodeScaled(imageUri);
                if (bitmap == null) throw new IOException("The selected image could not be decoded.");
                TessBaseAPI engine = getOcr();
                String text;
                try {
                    engine.setImage(bitmap);
                    text = engine.getUTF8Text();
                } finally {
                    engine.clear();
                }
                success(callback, text == null ? "" : text.trim());
            } catch (Throwable error) {
                fail(callback, safeMessage(error));
            } finally {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
        });
    }

    private synchronized TessBaseAPI getOcr() throws Exception {
        ensureOpen();
        if (ocr == null) {
            TessBaseAPI candidate = new TessBaseAPI();
            boolean initialized = false;
            try {
                initialized = candidate.init(new File(packageDirectory, "model").getAbsolutePath(),
                        "fas+eng", TessBaseAPI.OEM_LSTM_ONLY);
                if (!initialized) throw new IllegalStateException("Could not initialize Persian/English OCR.");
                candidate.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
                ocr = candidate;
            } finally {
                if (!initialized) candidate.recycle();
            }
        }
        return ocr;
    }

    /** Launches Google's on-device document scanner UI with edge detection and perspective crop. */
    public void startDocumentScan(Activity activity, Callback callback) {
        if (activity == null) {
            fail(callback, "The scanner needs an active Link screen.");
            return;
        }
        if (activity.isFinishing() || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
            fail(callback, "The Link screen is no longer active. Reopen Document Scanner and try again.");
            return;
        }
        synchronized (this) {
            if (closed) {
                fail(callback, "Document Editor is closed.");
                return;
            }
            if (pendingDocumentCallback != null) {
                fail(callback, "A document scan is already in progress.");
                return;
            }
            pendingDocumentCallback = callback;
        }
        try {
            initializeMlKitContext(app);
            GmsDocumentScannerOptions options = new GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setPageLimit(30)
                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                            GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                    .build();
            GmsDocumentScanner scanner = GmsDocumentScanning.getClient(options);
            if (scanner == null) {
                throw new IllegalStateException("Google document scanner is unavailable. Update Google Play services.");
            }
            com.google.android.gms.tasks.Task<android.content.IntentSender> launchTask =
                    scanner.getStartScanIntent(activity);
            if (launchTask == null) {
                throw new IllegalStateException("Google document scanner did not create a launch request.");
            }
            launchTask.addOnSuccessListener(sender -> {
                if (sender == null) {
                    completeDocumentFailure("Google document scanner returned an empty launch request.");
                    return;
                }
                if (activity.isFinishing()
                        || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
                    completeDocumentFailure("The Link screen closed before the scanner could open.");
                    return;
                }
                try {
                    if (callback == null) {
                        completeDocumentFailure("The document scanner callback is unavailable.");
                        return;
                    }
                    // The host Activity owns the Activity Result API launcher. Keeping the
                    // launch in the host avoids mixing plugin DEX activity-result dispatch
                    // with the Activity's lifecycle/result routing.
                    callback.onIntentSender(sender);
                } catch (Throwable error) {
                    completeDocumentFailure(safeMessage(error));
                }
            }).addOnFailureListener(error -> completeDocumentFailure(safeMessage(error)));
        } catch (Throwable error) {
            completeDocumentFailure(safeMessage(error));
        }
    }

    /** Backward-compatible result bridge for hosts still using request codes. */
    public boolean handleActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_DOCUMENT_SCAN) return false;
        handleDocumentScanResult(resultCode, data);
        return true;
    }

    /** Called by Link's ActivityResultLauncher after Google's scanner UI returns. */
    public void handleDocumentScanResult(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            completeDocumentFailure("Document scanning was cancelled.");
            return;
        }
        final GmsDocumentScanningResult result;
        try {
            result = GmsDocumentScanningResult.fromActivityResultIntent(data);
            if (result == null) throw new IOException("The scanner returned no result.");
        } catch (Throwable error) {
            completeDocumentFailure(safeMessage(error));
            return;
        }
        final Callback callback;
        synchronized (this) {
            callback = pendingDocumentCallback;
            pendingDocumentCallback = null;
        }
        worker.execute(() -> {
            try {
                int savedPages = 0;
                if (result.getPages() != null) {
                    for (GmsDocumentScanningResult.Page page : result.getPages()) {
                        if (page == null) continue;
                        Uri image = page.getImageUri();
                        if (image != null) {
                            saveImageToGallery(image, savedPages + 1);
                            savedPages++;
                        }
                    }
                }
                boolean pdfSaved = false;
                Uri pdfUri = result.getPdf() == null ? null : result.getPdf().getUri();
                if (pdfUri != null) {
                    savePdfToDownloads(pdfUri);
                    pdfSaved = true;
                }
                if (savedPages == 0 && !pdfSaved) {
                    throw new IOException("The scanner returned no pages or PDF.");
                }
                success(callback, "DOCUMENT_SCAN_SAVED:" + savedPages + ":" + (pdfSaved ? "1" : "0"));
            } catch (Throwable error) {
                fail(callback, safeMessage(error));
            }
        });
    }

    /** Clears the pending scan if the host could not launch the returned IntentSender. */
    public void handleDocumentScanLaunchFailure(String message) {
        completeDocumentFailure(message);
    }

    /** QR and common 1D/2D barcode scanning, with Google Play services providing the scanner UI. */
    public void startCodeScan(Activity activity, Callback callback) {
        if (activity == null) {
            fail(callback, "The scanner needs an active Link screen.");
            return;
        }
        try {
            initializeMlKitContext(app);
        } catch (Throwable error) {
            fail(callback, safeMessage(error));
            return;
        }
        try {
            GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(
                            Barcode.FORMAT_QR_CODE,
                            Barcode.FORMAT_CODE_128,
                            Barcode.FORMAT_CODE_39,
                            Barcode.FORMAT_CODE_93,
                            Barcode.FORMAT_CODABAR,
                            Barcode.FORMAT_EAN_13,
                            Barcode.FORMAT_EAN_8,
                            Barcode.FORMAT_ITF,
                            Barcode.FORMAT_UPC_A,
                            Barcode.FORMAT_UPC_E,
                            Barcode.FORMAT_PDF417,
                            Barcode.FORMAT_AZTEC,
                            Barcode.FORMAT_DATA_MATRIX)
                    .enableAutoZoom()
                    .build();
            GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(activity, options);
            if (scanner == null) {
                fail(callback, "Google Code Scanner could not be initialized. Check Google Play services and try again.");
                return;
            }
            com.google.android.gms.tasks.Task<Barcode> scanTask = scanner.startScan();
            if (scanTask == null) {
                fail(callback, "Google Code Scanner did not return a scan task. Check Google Play services and try again.");
                return;
            }
            scanTask.addOnSuccessListener(barcode -> {
                if (barcode == null) {
                    fail(callback, "The scanner returned an empty result.");
                    return;
                }
                String value = barcode.getRawValue();
                if (value == null || value.trim().isEmpty()) {
                    fail(callback, "No readable barcode data was returned.");
                } else {
                    success(callback, barcodeFormatName(barcode.getFormat()) + "\n" + value);
                }
            }).addOnCanceledListener(() -> fail(callback, "Scanning was cancelled."))
                    .addOnFailureListener(error -> fail(callback, safeMessage(error)));
        } catch (Throwable error) {
            fail(callback, safeMessage(error));
        }
    }

    /**
     * Initialize the ML Kit Common runtime from this plugin's own DEX class loader.
     *
     * Smart Translate cannot rely on MlKit.initialize(Context): its isolated DEX does
     * not inherit the host APK's manifest component discovery. It explicitly registers
     * CommonComponentRegistrar and verifies that Google Play Services + ML Kit classes
     * resolve from the same plugin loader. Document Editor uses the same safe pattern,
     * but registers only the Common components required by the document/code scanners.
     */
    private static synchronized void initializeMlKitContext(Context context) throws Exception {
        try {
            if (context == null) {
                throw new IllegalArgumentException("An application context is required for ML Kit.");
            }
            ClassLoader pluginLoader = DocumentEditorPlugin.class.getClassLoader();

            // Prevent a host copy of GMS Preconditions from being mixed with plugin-local
            // ML Kit Common classes. Smart Translate performs this exact compatibility check.
            Class<?> preconditions = Class.forName(
                    "com.google.android.gms.common.internal.Preconditions", false, pluginLoader);
            if (preconditions.getClassLoader() != pluginLoader) {
                throw new LinkageError(
                        "Google Play Services Preconditions resolved from the host APK, not the Document Editor plugin DEX.");
            }
            Method checkState = preconditions.getDeclaredMethod("checkState", boolean.class, Object.class);
            if (!java.lang.reflect.Modifier.isStatic(checkState.getModifiers())) {
                throw new LinkageError("Plugin-local Preconditions.checkState(boolean, Object) is not static.");
            }

            Class<?> mlKitContext = Class.forName(
                    "com.google.mlkit.common.sdkinternal.MlKitContext", true, pluginLoader);
            if (mlKitContext.getClassLoader() != pluginLoader) {
                throw new LinkageError("ML Kit Common resolved outside the Document Editor plugin DEX.");
            }

            // Reuse only the context belonging to this isolated plugin loader.
            try {
                mlKitContext.getMethod("getInstance").invoke(null);
                verifyScannerClasses(pluginLoader);
                return;
            } catch (InvocationTargetException notInitialized) {
                if (!(notInitialized.getCause() instanceof IllegalStateException)) {
                    throw notInitialized;
                }
            }

            Class<?> registrarInterface = Class.forName(
                    "com.google.firebase.components.ComponentRegistrar", true, pluginLoader);
            if (registrarInterface.getClassLoader() != pluginLoader) {
                throw new LinkageError("Firebase ComponentRegistrar resolved outside the Document Editor plugin DEX.");
            }
            List<Object> registrars = new ArrayList<>();
            registrars.add(createRegistrar(pluginLoader,
                    "com.google.mlkit.common.internal.CommonComponentRegistrar", registrarInterface));

            Method initialize = mlKitContext.getMethod("initialize", Context.class, List.class);
            Object initializedContext = initialize.invoke(null, context, registrars);
            if (initializedContext == null) {
                throw new IllegalStateException("ML Kit returned an empty Document Editor context.");
            }
            verifyScannerClasses(pluginLoader);
        } catch (Exception | LinkageError error) {
            Throwable cause = error instanceof InvocationTargetException
                    && ((InvocationTargetException) error).getCause() != null
                    ? ((InvocationTargetException) error).getCause() : error;
            throw new IllegalStateException(
                    "ML Kit scanner components could not be initialized from the Document Editor plugin.",
                    cause);
        }
    }

    private static Object createRegistrar(ClassLoader loader, String className,
            Class<?> registrarInterface) throws Exception {
        if (registrarInterface.getClassLoader() != loader) {
            throw new SecurityException("ComponentRegistrar was not loaded from the Document Editor plugin DEX.");
        }
        Class<?> registrarClass = Class.forName(className, true, loader);
        if (registrarClass.getClassLoader() != loader) {
            throw new SecurityException("ML Kit registrar was not loaded from the Document Editor plugin DEX: "
                    + className);
        }
        Object registrar = registrarClass.getDeclaredConstructor().newInstance();
        if (!registrarInterface.isInstance(registrar)) {
            throw new SecurityException("ML Kit registrar is not linked to the plugin-local component API: "
                    + className);
        }
        return registrar;
    }

    private static void verifyScannerClasses(ClassLoader loader) {
        if (GmsDocumentScanning.class.getClassLoader() != loader
                || GmsBarcodeScanning.class.getClassLoader() != loader
                || Barcode.class.getClassLoader() != loader) {
            throw new LinkageError(
                    "Document and barcode scanner APIs were not loaded from the Document Editor plugin DEX.");
        }
    }

    private static String barcodeFormatName(int format) {
        switch (format) {
            case Barcode.FORMAT_QR_CODE: return "QR Code";
            case Barcode.FORMAT_CODE_128: return "Code 128";
            case Barcode.FORMAT_CODE_39: return "Code 39";
            case Barcode.FORMAT_CODE_93: return "Code 93";
            case Barcode.FORMAT_CODABAR: return "Codabar";
            case Barcode.FORMAT_EAN_13: return "EAN-13";
            case Barcode.FORMAT_EAN_8: return "EAN-8";
            case Barcode.FORMAT_ITF: return "ITF";
            case Barcode.FORMAT_UPC_A: return "UPC-A";
            case Barcode.FORMAT_UPC_E: return "UPC-E";
            case Barcode.FORMAT_PDF417: return "PDF417";
            case Barcode.FORMAT_AZTEC: return "Aztec";
            case Barcode.FORMAT_DATA_MATRIX: return "Data Matrix";
            default: return "Barcode";
        }
    }

    /** Creates a multi-page PDF from editable text and an optional selected image. */
    public void exportPdf(String text, Uri imageUri, Uri destination, Callback callback) {
        exportPdfHtml(xmlEscape(text == null ? "" : text).replace("\n", "<br>"), imageUri, destination, Typeface.DEFAULT, callback);
    }

    /** Exports styled HTML generated by Link's rich-text editor. */
    public void exportPdfHtml(String html, Uri imageUri, Uri destination, Typeface defaultTypeface, Callback callback) {
        worker.execute(() -> {
            Bitmap bitmap = null;
            PdfDocument document = new PdfDocument();
            try {
                ensureOpen();
                if ((text == null || text.trim().isEmpty()) && imageUri == null) {
                    throw new IllegalArgumentException("Add text or an image before exporting.");
                }
                if (imageUri != null) {
                    bitmap = decodeScaled(imageUri);
                    if (bitmap == null) throw new IOException("The selected image could not be decoded.");
                }
                SpannableStringBuilder richText = new SpannableStringBuilder(parseRichHtml(html));
                applyPdfFontSpans(richText, defaultTypeface == null ? Typeface.DEFAULT : defaultTypeface);
                TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                textPaint.setColor(0xff202124);
                textPaint.setTextSize(12f);
                textPaint.setTypeface(defaultTypeface == null ? Typeface.DEFAULT : defaultTypeface);
                int pageWidth = 595;
                int pageHeight = 842;
                int contentWidth = pageWidth - 80;
                StaticLayout layout = StaticLayout.Builder.obtain(
                        richText, 0, richText.length(), textPaint, contentWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(true)
                        .build();
                int firstPageTop = bitmap == null ? 58 : 390;
                int line = 0;
                int pageNumber = 0;
                do {
                    pageNumber++;
                    int top = pageNumber == 1 ? firstPageTop : 58;
                    int availableHeight = pageHeight - top - 54;
                    int startLine = line;
                    while (line < layout.getLineCount()
                            && layout.getLineBottom(line) - layout.getLineTop(startLine) <= availableHeight) {
                        line++;
                    }
                    if (line == startLine && line < layout.getLineCount()) line++;
                    PdfDocument.Page page = document.startPage(
                            new PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create());
                    Canvas canvas = page.getCanvas();
                    Paint heading = new Paint(Paint.ANTI_ALIAS_FLAG);
                    heading.setColor(0xff27346b);
                    heading.setTextSize(20f);
                    heading.setFakeBoldText(true);
                    canvas.drawText("Link Document", 40, 38, heading);
                    if (pageNumber == 1 && bitmap != null) {
                        RectF target = new RectF(40, 62, pageWidth - 40, 370);
                        float scale = Math.min(target.width() / bitmap.getWidth(),
                                target.height() / bitmap.getHeight());
                        float width = bitmap.getWidth() * scale;
                        float height = bitmap.getHeight() * scale;
                        float left = target.centerX() - width / 2f;
                        float topImage = target.centerY() - height / 2f;
                        canvas.drawBitmap(bitmap, null,
                                new RectF(left, topImage, left + width, topImage + height), null);
                    }
                    canvas.save();
                    canvas.clipRect(40, top, pageWidth - 40, pageHeight - 54);
                    canvas.translate(40, top - layout.getLineTop(startLine));
                    layout.draw(canvas);
                    canvas.restore();
                    document.finishPage(page);
                } while (line < layout.getLineCount());
                try (OutputStream output = app.getContentResolver().openOutputStream(destination, "w")) {
                    if (output == null) throw new IOException("Could not open the PDF destination.");
                    document.writeTo(output);
                }
                success(callback, "PDF_SAVED");
            } catch (Throwable error) {
                fail(callback, safeMessage(error));
            } finally {
                document.close();
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
        });
    }

    /** Creates an editable Word document and embeds the optional source image. */
    public void exportDocx(String text, Uri imageUri, Uri destination, Callback callback) {
        exportDocxHtml(xmlEscape(text == null ? "" : text).replace("\n", "<br>"), imageUri, destination, Typeface.DEFAULT, callback);
    }

    /** Creates an editable DOCX while preserving rich-text spans and paragraph alignment. */
    public void exportDocxHtml(String html, Uri imageUri, Uri destination, Typeface defaultTypeface, Callback callback) {
        worker.execute(() -> {
            Bitmap bitmap = null;
            try {
                ensureOpen();
                if ((text == null || text.trim().isEmpty()) && imageUri == null) {
                    throw new IllegalArgumentException("Add text or an image before exporting.");
                }
                if (imageUri != null) {
                    bitmap = decodeScaled(imageUri);
                    if (bitmap == null) throw new IOException("The selected image could not be decoded.");
                }
                try (OutputStream raw = app.getContentResolver().openOutputStream(destination, "w")) {
                    if (raw == null) throw new IOException("Could not open the Word document destination.");
                    Spanned richText = parseRichHtml(html);
                    writeDocx(raw, richText, bitmap);
                }
                success(callback, "DOCX_SAVED");
            } catch (Throwable error) {
                fail(callback, safeMessage(error));
            } finally {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
        });
    }

    private void writeDocx(OutputStream output, Spanned text, Bitmap image) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            put(zip, "[Content_Types].xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + (image == null ? "" : "<Default Extension=\"png\" ContentType=\"image/png\"/>")
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                    + "</Types>");
            put(zip, "_rels/.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                    + "</Relationships>");
            StringBuilder body = new StringBuilder();
            int paragraphStart = 0;
            for (int i = 0; i <= text.length(); i++) {
                if (i == text.length() || text.charAt(i) == '\\n') {
                    appendDocxParagraph(body, text, paragraphStart, i);
                    paragraphStart = i + 1;
                }
            }
            long imageWidthEmu = 5486400L;
            long imageHeightEmu = 3200400L;
            if (image != null) {
                double imageScale = Math.min(5486400d / image.getWidth(), 7315200d / image.getHeight());
                imageWidthEmu = Math.round(image.getWidth() * imageScale);
                imageHeightEmu = Math.round(image.getHeight() * imageScale);
                body.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
                        .append("<wp:extent cx=\"").append(imageWidthEmu).append("\" cy=\"").append(imageHeightEmu).append("\"/>")
                        .append("<wp:docPr id=\"1\" name=\"Scanned image\"/>")
                        .append("<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">")
                        .append("<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                        .append("<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                        .append("<pic:nvPicPr><pic:cNvPr id=\"0\" name=\"image1.png\"/><pic:cNvPicPr/></pic:nvPicPr>")
                        .append("<pic:blipFill><a:blip r:embed=\"rId2\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                        .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(imageWidthEmu).append("\" cy=\"").append(imageHeightEmu).append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
                        .append("</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>");
            }
            put(zip, "word/document.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
                    + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\">"
                    + "<w:body>" + body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                    + "<w:pgMar w:top=\"900\" w:right=\"900\" w:bottom=\"900\" w:left=\"900\"/>"
                    + "</w:sectPr></w:body></w:document>");
            if (image != null) {
                put(zip, "word/_rels/document.xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image1.png\"/>"
                        + "</Relationships>");
                zip.putNextEntry(new ZipEntry("word/media/image1.png"));
                image.compress(Bitmap.CompressFormat.PNG, 100, zip);
                zip.closeEntry();
            } else {
                put(zip, "word/_rels/document.xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"/>");
            }
        }
    }



    private static Spanned parseRichHtml(String html) {
        String value = html == null ? "" : html;
        return Build.VERSION.SDK_INT >= 24
                ? Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY)
                : Html.fromHtml(value);
    }

    private static String getTypefaceFamily(TypefaceSpan span) {
        try {
            Method method = TypefaceSpan.class.getMethod("getFamily");
            Object value = method.invoke(span);
            return value == null ? null : String.valueOf(value);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void applyPdfFontSpans(Spanned text, Typeface defaultTypeface) {
        TypefaceSpan[] spans = text.getSpans(0, text.length(), TypefaceSpan.class);
        Typeface dm = null;
        for (TypefaceSpan span : spans) {
            String family = getTypefaceFamily(span);
            Typeface selected = defaultTypeface;
            if (family != null && family.toLowerCase(java.util.Locale.ROOT).contains("dm serif")) {
                if (dm == null) {
                    try { dm = Typeface.createFromAsset(app.getAssets(), "fonts/dm_serif_display_link.ttf"); }
                    catch (RuntimeException ignored) { dm = Typeface.SERIF; }
                }
                selected = dm;
            }
            int start = text.getSpanStart(span), end = text.getSpanEnd(span);
            text.removeSpan(span);
            text.setSpan(new PdfTypefaceSpan(selected), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static final class PdfTypefaceSpan extends MetricAffectingSpan {
        private final Typeface typeface;
        PdfTypefaceSpan(Typeface typeface) { this.typeface = typeface; }
        @Override public void updateDrawState(TextPaint paint) { paint.setTypeface(typeface); }
        @Override public void updateMeasureState(TextPaint paint) { paint.setTypeface(typeface); }
    }

    private static void appendDocxParagraph(StringBuilder body, Spanned text, int start, int end) {
        String paragraph = text.subSequence(start, end).toString();
        boolean rtl = containsRtl(paragraph);
        AlignmentSpan.Standard[] alignments = text.getSpans(start, end, AlignmentSpan.Standard.class);
        String alignment = rtl ? "right" : "left";
        if (alignments.length > 0) {
            Layout.Alignment value = alignments[alignments.length - 1].getAlignment();
            if (value == Layout.Alignment.ALIGN_CENTER) alignment = "center";
            else if (value == Layout.Alignment.ALIGN_OPPOSITE) alignment = rtl ? "left" : "right";
            else if (value == Layout.Alignment.ALIGN_NORMAL) alignment = rtl ? "right" : "left";
        }
        body.append("<w:p><w:pPr>");
        if (rtl) body.append("<w:bidi/>");
        body.append("<w:jc w:val=\"").append(alignment).append("\"/></w:pPr>");
        appendDocxRuns(body, text, start, end);
        body.append("</w:p>");
    }

    private static void appendDocxRuns(StringBuilder body, Spanned text, int start, int end) {
        int runStart = start;
        String previousStyle = null;
        for (int i = start; i <= end; i++) {
            String style = i == end ? null : docxStyleAt(text, i);
            if (previousStyle != null && !previousStyle.equals(style)) {
                appendDocxRun(body, text, runStart, i, previousStyle);
                runStart = i;
            }
            previousStyle = style;
        }
    }

    private static String docxStyleAt(Spanned text, int index) {
        StringBuilder key = new StringBuilder();
        for (StyleSpan span : text.getSpans(index, index + 1, StyleSpan.class)) key.append("s").append(span.getStyle());
        if (text.getSpans(index, index + 1, UnderlineSpan.class).length > 0) key.append("u");
        if (text.getSpans(index, index + 1, StrikethroughSpan.class).length > 0) key.append("x");
        ForegroundColorSpan[] colors = text.getSpans(index, index + 1, ForegroundColorSpan.class);
        if (colors.length > 0) key.append("c").append(colors[colors.length - 1].getForegroundColor());
        AbsoluteSizeSpan[] sizes = text.getSpans(index, index + 1, AbsoluteSizeSpan.class);
        if (sizes.length > 0) key.append("z").append(sizes[sizes.length - 1].getSize());
        TypefaceSpan[] fonts = text.getSpans(index, index + 1, TypefaceSpan.class);
        if (fonts.length > 0) key.append("f").append(getTypefaceFamily(fonts[fonts.length - 1]));
        return key.toString();
    }

    private static void appendDocxRun(StringBuilder body, Spanned text, int start, int end, String styleKey) {
        if (end <= start) return;
        StyleSpan[] styles = text.getSpans(start, start + 1, StyleSpan.class);
        boolean bold = false, italic = false;
        for (StyleSpan span : styles) {
            bold |= (span.getStyle() & Typeface.BOLD) != 0;
            italic |= (span.getStyle() & Typeface.ITALIC) != 0;
        }
        boolean underline = text.getSpans(start, start + 1, UnderlineSpan.class).length > 0;
        boolean strike = text.getSpans(start, start + 1, StrikethroughSpan.class).length > 0;
        ForegroundColorSpan[] colors = text.getSpans(start, start + 1, ForegroundColorSpan.class);
        AbsoluteSizeSpan[] sizes = text.getSpans(start, start + 1, AbsoluteSizeSpan.class);
        TypefaceSpan[] fonts = text.getSpans(start, start + 1, TypefaceSpan.class);
        String family = fonts.length > 0 && getTypefaceFamily(fonts[fonts.length - 1]) != null
                ? getTypefaceFamily(fonts[fonts.length - 1]) : "Estedad";
        body.append("<w:r><w:rPr><w:rFonts w:ascii=\"").append(xmlEscape(family))
                .append("\" w:hAnsi=\"").append(xmlEscape(family)).append("\" w:eastAsia=\"")
                .append(xmlEscape(family)).append("\" w:cs=\"").append(xmlEscape(family)).append("\"/>");
        if (bold) body.append("<w:b/><w:bCs/>");
        if (italic) body.append("<w:i/><w:iCs/>");
        if (underline) body.append("<w:u w:val=\"single\"/>");
        if (strike) body.append("<w:strike/>");
        if (colors.length > 0) body.append("<w:color w:val=\"")
                .append(String.format(java.util.Locale.ROOT, "%06X", colors[colors.length - 1].getForegroundColor() & 0xFFFFFF))
                .append("\"/>");
        if (sizes.length > 0) {
            int halfPoints = Math.max(12, Math.round(sizes[sizes.length - 1].getSize() * 1.5f));
            body.append("<w:sz w:val=\"").append(halfPoints).append("\"/><w:szCs w:val=\"")
                    .append(halfPoints).append("\"/>");
        }
        body.append("</w:rPr><w:t xml:space=\"preserve\">")
                .append(xmlEscape(text.subSequence(start, end).toString()))
                .append("</w:t></w:r>");
    }

    private static boolean containsRtl(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if ((character >= 0x0590 && character <= 0x08ff)
                    || (character >= 0xfb1d && character <= 0xfdff)
                    || (character >= 0xfe70 && character <= 0xfeff)) {
                return true;
            }
        }
        return false;
    }

    private static void put(ZipOutputStream zip, String name, String value) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String xmlEscape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    private Bitmap decodeScaled(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (java.io.InputStream input = app.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Could not read the selected image.");
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int sample = 1;
        while (bounds.outWidth / sample > MAX_IMAGE_DIMENSION
                || bounds.outHeight / sample > MAX_IMAGE_DIMENSION) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (java.io.InputStream input = app.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Could not read the selected image.");
            return BitmapFactory.decodeStream(input, null, options);
        }
    }

    private Uri saveImageToGallery(Uri source, int index) throws Exception {
        String name = "Link-Scan-" + System.currentTimeMillis() + "-" + index + ".jpg";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= 29) {
            values.put("relative_path",
                    Environment.DIRECTORY_PICTURES + "/Link Scans");
            values.put("is_pending", 1);
        }
        Uri target = app.getContentResolver().insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (target == null) throw new IOException("Could not create a gallery image.");
        try (java.io.InputStream input = app.getContentResolver().openInputStream(source);
             OutputStream output = app.getContentResolver().openOutputStream(target, "w")) {
            if (input == null || output == null) throw new IOException("Could not save the scanned page.");
            copy(input, output);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues ready = new ContentValues();
            ready.put("is_pending", 0);
            app.getContentResolver().update(target, ready, null, null);
        }
        return target;
    }

    private Uri savePdfToDownloads(Uri source) throws Exception {
        String name = "Link-Scan-" + System.currentTimeMillis() + ".pdf";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
            values.put("relative_path", Environment.DIRECTORY_DOWNLOADS + "/Link");
            values.put("is_pending", 1);
            Uri target = app.getContentResolver().insert(Uri.parse("content://media/external/downloads"), values);
            if (target == null) throw new IOException("Could not create the scanned PDF.");
            try (java.io.InputStream input = app.getContentResolver().openInputStream(source);
                 OutputStream output = app.getContentResolver().openOutputStream(target, "w")) {
                if (input == null || output == null) throw new IOException("Could not save the scanned PDF.");
                copy(input, output);
            }
            ContentValues ready = new ContentValues();
            ready.put("is_pending", 0);
            app.getContentResolver().update(target, ready, null, null);
            return target;
        }
        File directory = new File(app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Link");
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("Could not create document storage.");
        File target = new File(directory, name);
        try (java.io.InputStream input = app.getContentResolver().openInputStream(source);
             OutputStream output = new java.io.FileOutputStream(target)) {
            if (input == null) throw new IOException("Could not read the scanned PDF.");
            copy(input, output);
        }
        return Uri.fromFile(target);
    }

    private static void copy(java.io.InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[32 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    }

    private void completeDocumentFailure(String message) {
        Callback callback;
        synchronized (this) {
            callback = pendingDocumentCallback;
            pendingDocumentCallback = null;
        }
        if (callback == null) return;
        fail(callback, message == null || message.trim().isEmpty()
                ? "Document scanning failed without an error description." : message);
    }

    private static void success(Callback callback, String value) {
        if (callback != null) callback.onSuccess(value == null ? "" : value);
    }

    private static void fail(Callback callback, String message) {
        if (callback != null) callback.onFailure(message == null ? "The operation failed." : message);
    }

    private String safeMessage(Throwable error) {
        if (error == null) return "The operation failed.";
        // Keep the full exception in Logcat and route it into Link's existing,
        // user-consented crash-report flow for temporary Document Editor diagnostics.
        Log.e("LinkDocumentEditor", "Document Editor operation failed", error);
        try {
            Class<?> reporter = Class.forName(
                    "eu.siacs.conversations.utils.ExceptionHelper", true, app.getClassLoader());
            Method record = reporter.getMethod(
                    "recordDocumentEditorFailure", Context.class, String.class, Throwable.class);
            record.invoke(null, app, "Document Editor scanner/OCR operation", error);
        } catch (Throwable reportingError) {
            Log.w("LinkDocumentEditor", "Could not queue Document Editor failure report",
                    reportingError);
        }
        Throwable root = error;
        // Reflection wrappers can be nested by Google Play services/ML Kit.
        for (int depth = 0; depth < 8
                && root instanceof java.lang.reflect.InvocationTargetException
                && ((java.lang.reflect.InvocationTargetException) root).getCause() != null;
                depth++) {
            root = ((java.lang.reflect.InvocationTargetException) root).getCause();
        }
        String message = root.getMessage();
        if (message == null || message.trim().isEmpty()) return root.getClass().getSimpleName();
        return root.getClass().getSimpleName() + ": " + message;
    }

    private synchronized void ensureOpen() {
        if (closed) throw new IllegalStateException("Document Editor is closed.");
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            pendingDocumentCallback = null;
        }
        // Queue native OCR cleanup behind any in-flight operation to avoid recycling
        // the Tesseract engine while JNI is still using it.
        try {
            worker.execute(() -> {
                synchronized (DocumentEditorPlugin.this) {
                    if (ocr != null) {
                        ocr.recycle();
                        ocr = null;
                    }
                }
            });
        } catch (RuntimeException ignored) {
            // The app process will reclaim native resources if the executor has already stopped.
        }
        worker.shutdown();
    }
}
