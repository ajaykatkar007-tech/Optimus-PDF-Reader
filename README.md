# Optimus PDF Reader (Android)

A free, open-source PDF reader and editor for Android. It covers the six
features that other apps put behind a ₹199/month or ₹790/year subscription —
without a subscription, without ads, and without sending your files anywhere.

Everything runs on the phone. No server, no account, no upload.

## The six "premium" features, and how they are done here

| Feature in the paid app | This app | Library |
|---|---|---|
| Convert files to PDF | Photos to PDF, text file to PDF | PDFBox |
| Edit text and add images | Text and image tools in the viewer | Android text renderer + PDFBox |
| Export PDFs to other formats | Pages to PNG, PDF to TXT | `PdfRenderer` + PDFBox |
| Recognise text in scans | OCR, English + Marathi | Tesseract4Android |
| View ad-free | No ads at all, nothing to pay | — |
| Combine multiple files | Merge any number of PDFs | PDFBox `PDFMergerUtility` |

## What it does

**Reader**
- Opens a PDF from storage, or from another app via "Open with"
- Recent files list
- Pinch and double-tap zoom, drag to pan, swipe to turn pages, page slider

**Editing (saved into a copy, the original is never touched)**
- **Highlight** — drag a box; becomes a real PDF text-markup annotation
- **Pen** — freehand ink annotation
- **Text** — tap where you want it, type; Marathi, Hindi, Tamil, Bengali all
  come out with correct letter shapes
- **Image** — pick a photo and tap the page to place it
- **Undo** the last change
- **Save copy** — writes everything into a new PDF and opens the share sheet

**Tools screen**
- Combine several PDFs into one
- Convert photos to a PDF (one photo per page, fitted to A4)
- Convert a `.txt` file to PDF
- Export every page as a PNG
- Export the text of a PDF as `.txt`
- OCR a scan (PDF or photo) into `.txt` — English and Marathi together

## Why text is drawn as an image

PDF has no text shaping of its own: a PDF viewer draws whatever glyphs are in
the file, in the order the file lists them. Devanagari needs reordering and
conjuncts, so writing "क्ष" straight into a PDF content stream gives the wrong
shapes. This app therefore draws the text with Android's own text renderer into
a transparent bitmap and places that on the page. The result looks exactly like
the preview and works for every script Android can render.

The trade-off: text added this way is not selectable or searchable in the
finished PDF. For selectable text you would need a shaping engine (HarfBuzz)
plus an embedded OpenType font — a much bigger job, and the roadmap below says
where it goes.

## Project layout

```
app/src/main/java/com/example/pdfreader/
  App.kt            starts PDFBox (must run before any PDFBox call)
  MainActivity.kt   file picker, recent list, "Open with", Tools entry
  ViewerActivity.kt page state, tools, save + share
  PdfPageView.kt    page rendering, zoom/pan, gestures, PDF <-> view coordinates
  PdfDoc.kt         wrapper around PdfRenderer
  Annotation.kt     in-memory model: Highlight, Ink, Text, Picture
  PdfAnnotator.kt   writes annotations into a copy of the PDF
  ToolsActivity.kt  the tools screen
  PdfTools.kt       merge, images->PDF, text->PDF, PDF->images, PDF->text
  Ocr.kt            Tesseract wrapper, copies language data on first use
app/src/main/assets/tessdata/
  eng.traineddata   Tesseract 5 fast model, ~4 MB
  mar.traineddata   Tesseract 5 fast model, ~2 MB
```

The hard part of a PDF annotator is the coordinate mapping. A page has its own
size in *points* with the origin at the bottom-left; the screen has pixels with
the origin at the top-left, and a zoom matrix in between.
`PdfPageView.viewToPdf` and `PdfPageView.pdfToView` convert both ways —
everything else in the annotation code is bookkeeping.

## Libraries and licenses

| What | Library | License |
|---|---|---|
| Page rendering | `android.graphics.pdf.PdfRenderer` (platform, PDFium inside) | part of the OS |
| Read / write / merge PDFs | [TomRoush/PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) | Apache-2.0 |
| OCR | [adaptech-cz/Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) | Apache-2.0 |
| Language data | [tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast) | Apache-2.0 |
| UI | AndroidX AppCompat + Material 3 | Apache-2.0 |

Avoid **MuPDF** and **iText** if you want to stay closed-source: both are
AGPL-3.0, so you would have to publish your app's source or buy a commercial
licence. Nothing here has that problem.

## Build it

1. Android Studio (latest stable), Android SDK 34.
2. `File > Open` → this folder → let Gradle sync.
3. Run on a phone (API 24+) or emulator.

The first sync downloads the OCR library from JitPack (already configured in
`settings.gradle.kts`) and takes a few minutes.

Command line:

```bash
gradle wrapper          # once, the wrapper JAR is not in the zip
./gradlew installDebug
```

## Try this first

1. Open a text PDF → **Highlight** → drag across a line → tap **Read**.
2. **Text** → tap a blank spot → type `नमस्कार, हे मराठीत आहे` → **Add**.
3. **Image** → pick a photo → tap the page.
4. **Save copy** → open the shared file in another PDF app. The highlight and
   ink are real annotations; the text and image are part of the page.
5. **Tools** → Combine two PDFs → check the page count.
6. **Tools** → OCR a scanned page → the `.txt` should contain both English and
   Marathi.

## Roadmap

1. **Text search** — `PDFTextStripper` already pulls text; add a search box.
2. **Re-render on zoom** — the page is rendered once per page turn today, so
   heavy zoom looks soft.
3. **Page operations** — rotate, delete, reorder, extract. Short PDFBox calls.
4. **Selectable text insertion** — embed a Devanagari TTF and shape with
   HarfBuzz, so added text can be searched.
5. **Signatures** — draw a signature once, reuse it on any page.
6. **Password-protected PDFs** — `PDDocument.load(file, password)`; the platform
   renderer cannot open encrypted files, so this needs a PDFBox render path.

## Known limits of this version

- One page is held in memory at a time; there is no continuous scroll.
- Annotations live in memory until **Save copy**; leaving the viewer discards them.
- OCR is single-threaded: roughly 2–5 seconds per page on a mid-range phone.
- Text added with the Text tool is not selectable in the saved PDF (see above).
- Recent files are copied into private storage, so a large PDF is duplicated.
