package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Extracción de tablas con líneas usando PDFBox 3 (HU #3989, tarea 3993). No
 * usa Tabula: su última versión (1.0.5) depende de PDFBox 2 y es incompatible
 * con el PDFBox 3 que arrastra Tika. Detecta la grilla de líneas del content
 * stream y lee cada celda con texto espacial. Las tablas sin líneas no se
 * detectan: quedan para el camino multimodal (diferido). */
@Component
public final class PdfBoxTableExtractionAdapter implements TableExtractionPort {

  /** Diagnóstico de páginas no analizables. */
  private static final Logger LOG = LoggerFactory.getLogger(PdfBoxTableExtractionAdapter.class);
  /** Firma binaria obligatoria de todo PDF. */
  private static final String PDF_HEADER = "%PDF-";
  /** Tolerancia para considerar que un segmento es horizontal o vertical. */
  private static final float AXIS_TOLERANCE = 1.5f;
  /** Longitud mínima de un segmento para contarlo como línea de grilla. */
  private static final float MIN_SEGMENT = 4.0f;
  /** Distancia máxima entre dos bandas para fusionarlas: bordes dibujados como
   * rectángulos finos dejan dos líneas separadas por el grosor del trazo. */
  private static final float BAND_TOLERANCE = 3.0f;
  /** Índice del primer punto final de una curva Bézier (`c`). */
  private static final int CURVE_END_X = 4;
  /** Índice del segundo punto final de una curva Bézier (`c`). */
  private static final int CURVE_END_Y = 5;
  /** Índice de la coordenada X del punto final de `v`/`y`. */
  private static final int VY_END_X = 2;
  /** Índice de la coordenada Y del punto final de `v`/`y`. */
  private static final int VY_END_Y = 3;
  /** Índice de la altura en el operador de rectángulo (`re`). */
  private static final int RECT_HEIGHT_INDEX = 3;

  /** Filas mínimas para considerar una tabla real. */
  private final int minRows;

  /** Construye el adaptador con el mínimo de filas por defecto. */
  public PdfBoxTableExtractionAdapter() {
    this.minRows = 2;
  }

  @Override
  public List<ExtractedTable> extract(byte[] pdfBytes) {
    if (!isPdf(pdfBytes)) {
      return List.of();
    }
    List<ExtractedTable> tables = new ArrayList<>();
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
        collectPageTables(document, pageNumber, tables);
      }
    } catch (IOException | RuntimeException invalidPdf) {
      return List.of();
    }
    return mergeContinuationTables(tables);
  }

  /** Agrupa en una sola tabla las continuaciones de la página siguiente que
   * repiten el mismo encabezado, y descarta el encabezado duplicado (auditoría
   * EP-09, T06). Así un cuadro que cruza páginas genera fragmentos proporcionales
   * a su contenido real, en vez de uno por página con su encabezado repetido.
   * @param tables tablas extraídas, en orden de página
   * @return las tablas agrupadas, sin encabezados repetidos */
  private List<ExtractedTable> mergeContinuationTables(List<ExtractedTable> tables) {
    List<ExtractedTable> merged = new ArrayList<>();
    int lastPage = Integer.MIN_VALUE;
    for (ExtractedTable table : tables) {
      ExtractedTable previous = merged.isEmpty() ? null : merged.get(merged.size() - 1);
      if (previous != null && table.pageNumber() == lastPage + 1
          && isContinuation(previous, table)) {
        List<List<String>> rows = new ArrayList<>(previous.rows());
        rows.addAll(table.rows().subList(1, table.rows().size()));
        merged.set(
            merged.size() - 1, new ExtractedTable(previous.pageNumber(), rows, toMarkdown(rows)));
      } else {
        merged.add(table);
      }
      lastPage = table.pageNumber();
    }
    return merged;
  }

  /** @param previous tabla ya acumulada
   * @param next tabla de la página siguiente
   * @return {@code true} si {@code next} continúa a {@code previous}: mismo número
   *     de columnas y mismo encabezado (primera fila) */
  private static boolean isContinuation(ExtractedTable previous, ExtractedTable next) {
    return next.columnCount() == previous.columnCount()
        && next.rows().get(0).equals(previous.rows().get(0));
  }

  private void collectPageTables(
      PDDocument document, int pageNumber, List<ExtractedTable> tables) {
    try {
      PDPage page = document.getPage(pageNumber - 1);
      List<List<String>> rows =
          gridRows(document, page, pageNumber, LineCollector.collect(page));
      if (rows.size() >= minRows && rows.get(0).size() >= 2) {
        tables.add(new ExtractedTable(pageNumber, rows, toMarkdown(rows)));
      }
    } catch (IOException | RuntimeException unreadablePage) {
      LOG.warn("Página {} no analizable para tablas: {}", pageNumber, unreadablePage.getMessage());
    }
  }

  private List<List<String>> gridRows(
      PDDocument document, PDPage page, int pageNumber, List<Segment> segments) throws IOException {
    PDRectangle box = page.getCropBox();
    List<Float> yBands = yBands(segments, box.getUpperRightY());
    List<Float> xBands = xBands(segments, box.getLowerLeftX());
    if (yBands.size() < 2 || xBands.size() < 2) {
      return List.of();
    }
    String[][] cells = assignCells(document, pageNumber, yBands, xBands);
    List<List<String>> rows = new ArrayList<>(cells.length);
    for (String[] row : cells) {
      rows.add(normalize(row));
    }
    return rows;
  }

  private List<Float> yBands(List<Segment> segments, float topY) {
    SortedSet<Float> ys = new TreeSet<>();
    for (Segment segment : segments) {
      if (segment.isHorizontal()) {
        ys.add(topY - segment.y1());
      }
    }
    return mergeBands(ys);
  }

  private List<Float> xBands(List<Segment> segments, float leftX) {
    SortedSet<Float> xs = new TreeSet<>();
    for (Segment segment : segments) {
      if (segment.isVertical()) {
        xs.add(segment.x1() - leftX);
      }
    }
    return mergeBands(xs);
  }

  /** Agrupa bandas casi idénticas para no generar filas o columnas fantasma:
   * un borde dibujado como rectángulo fino aporta dos líneas a una distancia
   * menor que {@link #BAND_TOLERANCE}, que deben contar como una sola.
   * @param values coordenadas ordenadas de los bordes
   * @return las bandas fusionadas, en orden ascendente */
  private List<Float> mergeBands(SortedSet<Float> values) {
    List<Float> merged = new ArrayList<>();
    Float previous = null;
    for (Float value : values) {
      if (previous == null || value - previous > BAND_TOLERANCE) {
        merged.add(value);
        previous = value;
      }
    }
    return merged;
  }

  private String[][] assignCells(
      PDDocument document, int pageNumber, List<Float> yBands, List<Float> xBands)
      throws IOException {
    int rowCount = yBands.size() - 1;
    int colCount = xBands.size() - 1;
    String[][] cells = new String[rowCount][colCount];
    for (SpatialTextExtractor.SpatialTextItem item
        : SpatialTextExtractor.collect(document, pageNumber)) {
      int row = bandIndex(yBands, item.y());
      int col = bandIndex(xBands, item.x());
      if (row >= 0 && col >= 0) {
        cells[row][col] = append(cells[row][col], item.text());
      }
    }
    return cells;
  }

  private static String append(String current, String text) {
    return current == null || current.isBlank() ? text : current + " " + text;
  }

  private List<String> normalize(String... row) {
    List<String> cells = new ArrayList<>(row.length);
    for (String cell : row) {
      cells.add(cell == null ? "" : cell.trim());
    }
    return cells;
  }

  /** @param boundaries límites ordenados ascendente
   * @param value valor a ubicar
   * @return el índice de la banda que contiene el valor, o -1 si cae fuera */
  private static int bandIndex(List<Float> boundaries, float value) {
    if (value < boundaries.get(0) || value > boundaries.get(boundaries.size() - 1)) {
      return -1;
    }
    for (int i = 0; i < boundaries.size() - 1; i++) {
      if (value >= boundaries.get(i) && value < boundaries.get(i + 1)) {
        return i;
      }
    }
    return -1;
  }

  private String toMarkdown(List<List<String>> rows) {
    int columns = rows.get(0).size();
    StringBuilder markdown = new StringBuilder(markdownRow(rows.get(0), columns));
    markdown.append('\n');
    for (int i = 0; i < columns; i++) {
      markdown.append("| --- ");
    }
    markdown.append("|\n");
    for (int i = 1; i < rows.size(); i++) {
      markdown.append(markdownRow(rows.get(i), columns)).append('\n');
    }
    return markdown.toString().trim();
  }

  private String markdownRow(List<String> cells, int columns) {
    StringBuilder line = new StringBuilder("|");
    for (int i = 0; i < columns; i++) {
      line.append(' ').append(i < cells.size() ? cells.get(i) : "").append(" |");
    }
    return line.toString();
  }

  private boolean isPdf(byte[] pdfBytes) {
    return pdfBytes != null
        && pdfBytes.length >= PDF_HEADER.length()
        && PDF_HEADER.equals(
            new String(pdfBytes, 0, PDF_HEADER.length(), StandardCharsets.US_ASCII));
  }

  /** Segmento recto de la página en coordenadas de usuario.
   * @param x1 X del extremo inicial
   * @param y1 Y del extremo inicial
   * @param x2 X del extremo final
   * @param y2 Y del extremo final */
  private record Segment(float x1, float y1, float x2, float y2) {
    boolean isHorizontal() {
      return Math.abs(y1 - y2) <= AXIS_TOLERANCE && Math.abs(x1 - x2) >= MIN_SEGMENT;
    }

    boolean isVertical() {
      return Math.abs(x1 - x2) <= AXIS_TOLERANCE && Math.abs(y1 - y2) >= MIN_SEGMENT;
    }
  }

  /** Recolecta los segmentos de dibujo (`m`, `l`, `re`, `c`, `v`, `y`) de una
   * página aplicando la matriz de transformación vigente. */
  private static final class LineCollector extends PDFStreamEngine {
    /** Segmentos recolectados. */
    private final List<Segment> segments = new ArrayList<>();
    /** Punto actual del path (coordenada X). */
    private float currentX;
    /** Punto actual del path (coordenada Y). */
    private float currentY;

    static List<Segment> collect(PDPage page) throws IOException {
      LineCollector collector = new LineCollector();
      collector.processPage(page);
      return collector.segments;
    }

    @Override
    protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
      switch (operator.getName()) {
        case "m" -> move(number(operands, 0), number(operands, 1));
        case "l" -> line(number(operands, 0), number(operands, 1));
        case "c" -> line(number(operands, CURVE_END_X), number(operands, CURVE_END_Y));
        case "v", "y" -> line(number(operands, VY_END_X), number(operands, VY_END_Y));
        case "re" -> rectangle(
            number(operands, 0), number(operands, 1), number(operands, 2),
            number(operands, RECT_HEIGHT_INDEX));
        default -> super.processOperator(operator, operands);
      }
    }

    private void move(float x, float y) {
      Point2D.Float point = transform(x, y);
      currentX = point.x;
      currentY = point.y;
    }

    private void line(float x, float y) {
      Point2D.Float point = transform(x, y);
      segments.add(new Segment(currentX, currentY, point.x, point.y));
      currentX = point.x;
      currentY = point.y;
    }

    private void rectangle(float x, float y, float width, float height) {
      Point2D.Float bottomLeft = transform(x, y);
      Point2D.Float bottomRight = transform(x + width, y);
      Point2D.Float topRight = transform(x + width, y + height);
      Point2D.Float topLeft = transform(x, y + height);
      segments.add(new Segment(bottomLeft.x, bottomLeft.y, bottomRight.x, bottomRight.y));
      segments.add(new Segment(bottomRight.x, bottomRight.y, topRight.x, topRight.y));
      segments.add(new Segment(topRight.x, topRight.y, topLeft.x, topLeft.y));
      segments.add(new Segment(topLeft.x, topLeft.y, bottomLeft.x, bottomLeft.y));
      currentX = bottomLeft.x;
      currentY = bottomLeft.y;
    }

    private Point2D.Float transform(float x, float y) {
      return getGraphicsState().getCurrentTransformationMatrix().transformPoint(x, y);
    }

    private static float number(List<COSBase> operands, int index) {
      if (index >= operands.size() || !(operands.get(index) instanceof COSNumber number)) {
        return 0f;
      }
      return number.floatValue();
    }
  }
}
