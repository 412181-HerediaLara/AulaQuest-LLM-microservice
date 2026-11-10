package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/** Convierte el texto de un manual en un PDF real: líneas cortadas por el ancho, páginas, encabezado y pie. */
public final class HelpManualPdfFixture {

  /** Ancho de línea, en caracteres, antes de cortar. */
  private static final int WIDTH = 100;

  /** Líneas de cuerpo por página. */
  private static final int LINES_PER_PAGE = 48;

  private HelpManualPdfFixture() {
  }

  public static String adminManualText() throws IOException {
    try (InputStream in = HelpManualPdfFixture.class.getResourceAsStream("/help/manual-administradores.txt")) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /** Corta cada línea del texto en el ancho de página; las líneas en blanco se conservan. */
  static List<String> wrap(String text) {
    List<String> out = new ArrayList<>();
    for (String raw : text.split("\n", -1)) {
      if (raw.isBlank()) {
        out.add("");
        continue;
      }
      StringBuilder line = new StringBuilder();
      for (String word : raw.split(" ")) {
        if (line.length() + word.length() + 1 > WIDTH && !line.isEmpty()) {
          out.add(line.toString());
          line.setLength(0);
        }
        line.append(line.isEmpty() ? "" : " ").append(word);
      }
      out.add(line.toString());
    }
    return out;
  }

  public static byte[] pdf(String text, boolean keepBlankLines) throws IOException {
    List<String> lines = wrap(text);
    if (!keepBlankLines) {
      lines = lines.stream().filter(l -> !l.isBlank()).toList();
    }
    int pages = (lines.size() + LINES_PER_PAGE - 1) / LINES_PER_PAGE;
    try (PDDocument document = new PDDocument()) {
      var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      for (int p = 0; p < pages; p++) {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
          stream.beginText();
          stream.setFont(font, 9);
          stream.newLineAtOffset(40, 820);
          stream.showText("Manual del Administrador - Plataforma de Aprendizaje Gamificado");
          stream.endText();
          stream.beginText();
          stream.setFont(font, 9);
          stream.setLeading(13);
          stream.newLineAtOffset(40, 790);
          for (int i = p * LINES_PER_PAGE; i < Math.min(lines.size(), (p + 1) * LINES_PER_PAGE); i++) {
            stream.showText(lines.get(i));
            stream.newLine();
          }
          stream.endText();
          stream.beginText();
          stream.setFont(font, 9);
          stream.newLineAtOffset(40, 30);
          stream.showText("Página " + (p + 1) + " de " + pages);
          stream.endText();
        }
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }
}
