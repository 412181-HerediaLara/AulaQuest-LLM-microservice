package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/** Extrae el texto de una página del PDF con su posición espacial (PDFBox). */
final class SpatialTextExtractor {

  private SpatialTextExtractor() { }

  /** @param text texto del fragmento
   * @param x posición horizontal en la página
   * @param y posición vertical en la página
   * @param width ancho del fragmento
   * @param height alto del fragmento */
  record SpatialTextItem(String text, float x, float y, float width, float height) { }

  /** @param document PDF del que extraer texto
   * @param pageNumber página a inspeccionar (1-based)
   * @return los fragmentos de texto de esa página, con su posición */
  static List<SpatialTextItem> collect(PDDocument document, int pageNumber) throws IOException {
    Collector collector = new Collector();
    collector.setSortByPosition(true);
    collector.setStartPage(pageNumber);
    collector.setEndPage(pageNumber);
    collector.getText(document);
    return collector.items;
  }

  /** Stripper que además registra la posición de cada fragmento de texto. */
  private static final class Collector extends PDFTextStripper {
    /** Fragmentos de texto recolectados. */
    private final List<SpatialTextItem> items = new ArrayList<>();

    Collector() throws IOException {
      super();
    }

    @Override
    protected void writeString(String string, List<TextPosition> textPositions) throws IOException {
      if (string != null
          && !string.isBlank()
          && textPositions != null
          && !textPositions.isEmpty()) {
        float x = textPositions.get(0).getXDirAdj();
        float y = textPositions.get(0).getYDirAdj();
        float height = textPositions.get(0).getHeightDir();
        float width = 0;
        for (TextPosition tp : textPositions) {
          width += tp.getWidthDirAdj();
        }
        items.add(new SpatialTextItem(string.trim(), x, y, width, height));
      }
      super.writeString(string, textPositions);
    }
  }
}
