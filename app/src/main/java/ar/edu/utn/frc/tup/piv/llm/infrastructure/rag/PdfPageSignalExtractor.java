package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.util.Matrix;

/** Calcula señales por página de un PDF para el clasificador (HU #3989).
 * La cobertura de imagen mide el área <em>dibujada</em> en la página (aplicando
 * la matriz de transformación de cada imagen), no los píxeles del recurso: así
 * una foto chica de alta resolución no marca la página como figura dominante.
 * Se recorren también los Form XObjects anidados y las imágenes inline. */
final class PdfPageSignalExtractor {

  /** Área mínima por defecto, en unidades de página, para considerar una
   * imagen de contenido y no un ícono decorativo. */
  static final double DEFAULT_MIN_IMAGE_AREA = 80.0 * 60.0;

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
    if (pageArea <= 0) {
      return new PageSignals(0.0, hasTables, false);
    }
    double ratio = Math.min(1.0, placedImageArea(page) / pageArea);
    return new PageSignals(ratio, hasTables, false);
  }

  /** @param page página a medir
   * @return el área, en unidades de página, realmente cubierta por imágenes */
  private double placedImageArea(PDPage page) {
    ImageAreaEngine engine = new ImageAreaEngine(page, minImageArea);
    try {
      engine.processPage(page);
      return engine.placedArea();
    } catch (IOException unreadablePage) {
      return 0.0;
    }
  }

  /** Acumula el área dibujada de las imágenes de una página en unidades de
   * página (no píxeles): el determinante de la parte lineal de la matriz de
   * transformación da el área del paralelogramo al que queda mapeada la imagen.
   * El resto de operadores gráficos se ignora: solo interesa la cobertura. */
  private static final class ImageAreaEngine extends PDFGraphicsStreamEngine {
    /** Área mínima, en unidades de página, para contar una imagen. */
    private final double minImageArea;
    /** Área acumulada. */
    private double area;

    /** @param page página a recorrer
     * @param minImageAreaParam umbral de contenido por imagen */
    ImageAreaEngine(PDPage page, double minImageAreaParam) {
      super(page);
      this.minImageArea = minImageAreaParam;
    }

    @Override
    public void drawImage(PDImage pdImage) throws IOException {
      Matrix matrix = getGraphicsState().getCurrentTransformationMatrix();
      double scaleX = Math.abs(matrix.getScaleX());
      double scaleY = Math.abs(matrix.getScaleY());
      double placed = Math.abs(scaleX * scaleY - matrix.getShearX() * matrix.getShearY());
      if (placed >= minImageArea) {
        area += placed;
      }
    }

    /** @return el área acumulada por las imágenes de contenido */
    double placedArea() {
      return area;
    }

    @Override
    public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void clip(int windingRule) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void moveTo(float x, float y) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void lineTo(float x, float y) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public Point2D getCurrentPoint() {
      return new Point2D.Float(0f, 0f);
    }

    @Override
    public void closePath() {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void endPath() {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void strokePath() {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void fillPath(int windingRule) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void fillAndStrokePath(int windingRule) {
      // No aplica a la medición de cobertura.
    }

    @Override
    public void shadingFill(COSName shadingName) {
      // No aplica a la medición de cobertura.
    }
  }
}
