package ar.edu.utn.frc.tup.piv.llm.adapter.out.pdf;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/** Escribe texto con estilo en las hojas de un PDF: corta las líneas por ancho
 * y pasa a otra hoja cuando no entra. Usa las fuentes estándar (Helvetica y
 * Courier, codificación WinAnsi): un carácter que no tienen se cambia por uno
 * parecido o por un signo de pregunta. */
final class PdfLayout implements Closeable {
  /** Margen de la hoja, en puntos. */
  static final float MARGIN = 56f;
  /** Interlineado, como proporción del tamaño de letra. */
  private static final float LEADING = 1.4f;
  /** Unidades por punto de las métricas de las fuentes Type 1. */
  private static final float UNITS = 1000f;
  /** Tamaño del número de hoja. */
  private static final float FOOTER_SIZE = 9f;
  /** Sangría de un ítem de lista. */
  private static final float ITEM_INDENT = 16f;
  /** Reemplazos de caracteres que WinAnsi no tiene. */
  private static final Map<Character, String> FALLBACKS = Map.of('→', "->", '←', "<-", '≤', "<=",
      '≥', ">=", '≠', "!=", '≈', "~", ' ', " ", '−', "-", '✓', "v", '✗', "x");
  /** Separador entre palabras. */
  private static final String WORD_GAP = " ";

  /** Documento que se escribe. */
  private final PDDocument document;
  /** Tamaño de las hojas. */
  private final PDRectangle size;
  /** Fuente de cada estilo. */
  private final Map<PdfMarkdown.Style, PDFont> fonts = new EnumMap<>(PdfMarkdown.Style.class);
  /** Si cada carácter entra en la fuente, por fuente. */
  private final Map<PDFont, Map<Integer, Boolean>> encodable = new HashMap<>();
  /** Hoja en curso. */
  private PDPageContentStream stream;
  /** Si hay una hoja abierta para escribir. */
  private boolean streamOpen;
  /** Altura donde va la próxima línea. */
  private float y;

  /** @param documentParam documento que se escribe
   * @param sizeParam tamaño de las hojas */
  PdfLayout(PDDocument documentParam, PDRectangle sizeParam) {
    this.document = documentParam;
    this.size = sizeParam;
    fonts.put(PdfMarkdown.Style.PLAIN, new PDType1Font(Standard14Fonts.FontName.HELVETICA));
    fonts.put(PdfMarkdown.Style.BOLD, new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD));
    fonts.put(PdfMarkdown.Style.ITALIC, new PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE));
    fonts.put(PdfMarkdown.Style.CODE, new PDType1Font(Standard14Fonts.FontName.COURIER));
  }

  /** Empieza una hoja nueva.
   * @return la hoja
   * @throws IOException si no se puede escribir */
  PDPage newPage() throws IOException {
    closeStream();
    PDPage page = new PDPage(size);
    document.addPage(page);
    stream = new PDPageContentStream(document, page);
    streamOpen = true;
    y = size.getHeight() - MARGIN;
    return page;
  }

  /** Sigue escribiendo en una hoja que ya existe, desde arriba (el índice reservado).
   * @param page hoja
   * @throws IOException si no se puede escribir */
  void openOn(PDPage page) throws IOException {
    closeStream();
    stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true);
    streamOpen = true;
    y = size.getHeight() - MARGIN;
  }

  /** @return número de la hoja en curso, desde 1 */
  int pageNumber() {
    return document.getNumberOfPages();
  }

  /** @param points espacio vertical que se deja */
  void space(float points) {
    y -= points;
  }

  /** @param fraction parte de la altura útil desde arriba donde se ubica la
   *     próxima línea */
  void moveTo(float fraction) {
    y = size.getHeight() - MARGIN - (size.getHeight() - 2 * MARGIN) * fraction;
  }

  /** Escribe un bloque de texto cortado por ancho.
   * @param runs texto con su estilo
   * @param fontSize tamaño de letra
   * @param marker viñeta o número, o vacío
   * @throws IOException si no se puede escribir */
  void text(List<PdfMarkdown.Run> runs, float fontSize, String marker) throws IOException {
    float indent = marker.isEmpty() ? 0 : ITEM_INDENT;
    float width = size.getWidth() - 2 * MARGIN - indent;
    List<List<Word>> lines = wrap(words(runs), fontSize, width);
    for (int i = 0; i < lines.size(); i++) {
      ensureRoom(fontSize * LEADING);
      if (i == 0 && !marker.isEmpty()) {
        draw(List.of(new Word(safe(marker, PdfMarkdown.Style.PLAIN), PdfMarkdown.Style.PLAIN)), MARGIN, fontSize);
      }
      draw(lines.get(i), MARGIN + indent, fontSize);
      y -= fontSize * LEADING;
    }
  }

  /** Escribe una línea sin cortarla (código); lo que no entra se recorta.
   * @param line texto
   * @param fontSize tamaño de letra
   * @throws IOException si no se puede escribir */
  void raw(String line, float fontSize) throws IOException {
    ensureRoom(fontSize * LEADING);
    PDFont font = fonts.get(PdfMarkdown.Style.CODE);
    String text = safe(line, PdfMarkdown.Style.CODE);
    float width = size.getWidth() - 2 * MARGIN;
    while (!text.isEmpty() && font.getStringWidth(text) / UNITS * fontSize > width) {
      text = text.substring(0, text.length() - 1);
    }
    draw(List.of(new Word(text, PdfMarkdown.Style.CODE)), MARGIN, fontSize);
    y -= fontSize * LEADING;
  }

  /** Escribe una línea con texto a la izquierda y un número a la derecha (índice).
   * @param left texto
   * @param right número de hoja
   * @param fontSize tamaño de letra
   * @throws IOException si no se puede escribir */
  void entry(String left, String right, float fontSize) throws IOException {
    ensureRoom(fontSize * LEADING);
    PDFont font = fonts.get(PdfMarkdown.Style.PLAIN);
    String number = safe(right, PdfMarkdown.Style.PLAIN);
    float numberWidth = font.getStringWidth(number) / UNITS * fontSize;
    String title = safe(left, PdfMarkdown.Style.PLAIN);
    float max = size.getWidth() - 2 * MARGIN - numberWidth - fontSize * 2;
    while (!title.isEmpty() && font.getStringWidth(title) / UNITS * fontSize > max) {
      title = title.substring(0, title.length() - 1);
    }
    draw(List.of(new Word(title, PdfMarkdown.Style.PLAIN)), MARGIN, fontSize);
    draw(List.of(new Word(number, PdfMarkdown.Style.PLAIN)), size.getWidth() - MARGIN - numberWidth, fontSize);
    y -= fontSize * LEADING;
  }

  /** Escribe el número de hoja al pie de una hoja ya cerrada.
   * @param page hoja
   * @param number número
   * @throws IOException si no se puede escribir */
  void footer(PDPage page, int number) throws IOException {
    try (var footer = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true)) {
      PDFont font = fonts.get(PdfMarkdown.Style.PLAIN);
      String text = String.valueOf(number);
      float fontSize = FOOTER_SIZE;
      footer.beginText();
      footer.setFont(font, fontSize);
      footer.newLineAtOffset(size.getWidth() - MARGIN - font.getStringWidth(text) / UNITS * fontSize, MARGIN / 2);
      footer.showText(text);
      footer.endText();
    }
  }

  /** @param text texto
   * @param style estilo
   * @return el texto con solo los caracteres que tiene la fuente */
  String safe(String text, PdfMarkdown.Style style) {
    PDFont font = fonts.get(style);
    Map<Integer, Boolean> known = encodable.computeIfAbsent(font, unused -> new HashMap<>());
    StringBuilder clean = new StringBuilder(text.length());
    text.codePoints().forEach(codePoint -> {
      boolean fits = known.computeIfAbsent(codePoint, point -> fits(font, point));
      if (fits) {
        clean.appendCodePoint(codePoint);
      } else if (codePoint < Character.MIN_SUPPLEMENTARY_CODE_POINT
          && FALLBACKS.containsKey((char) codePoint)) {
        clean.append(FALLBACKS.get((char) codePoint));
      } else if (!Character.isISOControl(codePoint) && codePoint < Character.MIN_SUPPLEMENTARY_CODE_POINT) {
        clean.append('?');
      }
    });
    return clean.toString();
  }

  @Override
  public void close() throws IOException {
    closeStream();
  }

  private void ensureRoom(float height) throws IOException {
    if (!streamOpen || y - height < MARGIN) {
      newPage();
    }
  }

  private void draw(List<Word> line, float x, float fontSize) throws IOException {
    float cursor = x;
    for (Word word : line) {
      PDFont font = fonts.get(word.style());
      stream.beginText();
      stream.setFont(font, word.style() == PdfMarkdown.Style.CODE ? fontSize - 1 : fontSize);
      stream.newLineAtOffset(cursor, y - fontSize);
      stream.showText(word.text());
      stream.endText();
      cursor += width(word, fontSize) + width(WORD_GAP, word.style(), fontSize);
    }
  }

  private List<Word> words(List<PdfMarkdown.Run> runs) {
    List<Word> words = new ArrayList<>();
    for (PdfMarkdown.Run run : runs) {
      for (String part : run.text().split("\\s+")) {
        String clean = safe(part, run.style());
        if (!clean.isEmpty()) {
          words.add(new Word(clean, run.style()));
        }
      }
    }
    return words;
  }

  private List<List<Word>> wrap(List<Word> words, float fontSize, float width) throws IOException {
    List<List<Word>> lines = new ArrayList<>();
    List<Word> line = new ArrayList<>();
    float used = 0;
    for (Word word : words) {
      float wordWidth = width(word, fontSize);
      float spaceWidth = line.isEmpty() ? 0 : width(WORD_GAP, word.style(), fontSize);
      if (!line.isEmpty() && used + spaceWidth + wordWidth > width) {
        lines.add(List.copyOf(line));
        line.clear();
        used = 0;
        spaceWidth = 0;
      }
      line.add(word);
      used += spaceWidth + wordWidth;
    }
    if (!line.isEmpty()) {
      lines.add(List.copyOf(line));
    }
    return lines;
  }

  private float width(Word word, float fontSize) {
    return width(word.text(), word.style(), fontSize);
  }

  private float width(String text, PdfMarkdown.Style style, float fontSize) {
    try {
      float actual = style == PdfMarkdown.Style.CODE ? fontSize - 1 : fontSize;
      return fonts.get(style).getStringWidth(text) / UNITS * actual;
    } catch (IOException | IllegalArgumentException unmeasurable) {
      return text.length() * fontSize / 2;
    }
  }

  private void closeStream() throws IOException {
    if (streamOpen) {
      stream.close();
      streamOpen = false;
    }
  }

  private static boolean fits(PDFont font, int codePoint) {
    try {
      font.encode(new String(Character.toChars(codePoint)));
      return true;
    } catch (IOException | IllegalArgumentException unsupported) {
      return false;
    }
  }

  /** @param text palabra
   * @param style estilo */
  private record Word(String text, PdfMarkdown.Style style) { }
}
