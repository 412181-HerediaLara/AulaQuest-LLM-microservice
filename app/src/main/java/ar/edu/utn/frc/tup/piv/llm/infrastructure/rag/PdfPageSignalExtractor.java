package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Calcula señales por página de un PDF para el clasificador (HU #3989).
 * La cobertura de imagen es heurística: suma el área en píxeles de las
 * imágenes de contenido y la normaliza contra el área de la caja de página
 * (72 dpi). No usa la matriz de transformación, así que puede sobreestimar
 * una imagen escalada; alcanza para separar texto de figura dominante. */
final class PdfPageSignalExtractor {

  /** Área mínima por defecto, en unidades de página, para considerar una
   * imagen de contenido y no un ícono decorativo. */
  static final double DEFAULT_MIN_IMAGE_AREA = 80.0 * 60.0;

  /** Área de página a partir de la cual se considera medible. */
  private static final double MIN_PAGE_AREA = 0.0;

  /** Área mínima aplicada por esta instancia, en unidades de página. */
  private final double minImageArea;
  /** Detección de tablas con líneas (habilita el tipo TABLE). */
  private final TableExtractionPort tableExtraction;

  /** @param minImageAreaParam área mínima para considerar una imagen de contenido
   * @param tableExtractionParam detector de tablas con líneas */
  PdfPageSignalExtractor(double minImageAreaParam, TableExtractionPort tableExtractionParam) {
    this.minImageArea = minImageAreaParam;
    this.tableExtraction = tableExtractionParam;
  }

  /** @param pdfBytes contenido crudo del PDF
   * @return una señal por página, en orden; lista vacía si no es un PDF legible */
  List<PageSignals> extract(byte[] pdfBytes) {
    if (pdfBytes == null || pdfBytes.length == 0) {
      return List.of();
    }
    Set<Integer> tablePages = tablePages(pdfBytes);
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      List<PageSignals> signals = new ArrayList<>(document.getNumberOfPages());
      for (int index = 0; index < document.getNumberOfPages(); index++) {
        signals.add(signalsFor(document.getPage(index), tablePages.contains(index + 1)));
      }
      return signals;
    } catch (IOException | RuntimeException invalidPdf) {
      return List.of();
    }
  }

  private Set<Integer> tablePages(byte[] pdfBytes) {
    try {
      return tableExtraction.extract(pdfBytes).stream()
          .map(ExtractedTable::pageNumber)
          .collect(Collectors.toSet());
    } catch (RuntimeException notDetectable) {
      return Set.of();
    }
  }

  private PageSignals signalsFor(PDPage page, boolean hasTables) {
    PDRectangle box = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
    double pageArea = box.getWidth() * box.getHeight();
    if (pageArea <= MIN_PAGE_AREA) {
      return new PageSignals(0.0, hasTables, false);
    }
    double ratio = Math.min(1.0, imageArea(page.getResources()) / pageArea);
    return new PageSignals(ratio, hasTables, false);
  }

  private double imageArea(PDResources resources) {
    if (resources == null) {
      return 0.0;
    }
    double area = 0.0;
    for (COSName name : resources.getXObjectNames()) {
      area += imageArea(resources, name);
    }
    return area;
  }

  private double imageArea(PDResources resources, COSName name) {
    try {
      PDXObject xobject = resources.getXObject(name);
      if (!(xobject instanceof PDImageXObject image)) {
        return 0.0;
      }
      double candidate = (double) image.getWidth() * image.getHeight();
      return candidate >= minImageArea ? candidate : 0.0;
    } catch (IOException unreadableImage) {
      return 0.0;
    }
  }
}
