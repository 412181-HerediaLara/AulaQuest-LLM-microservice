package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Detección/decodificación 100% determinística (sin IA) de diagramas dentro de
 * un PDF, portada tal cual de
 * `demoLLMSpringAi/.../rag/service/PdfDiagramPositionService.java`: heurística
 * de bounding boxes + texto vectorial de la página (PDFBox), **no** el
 * pipeline de visión por computadora (OpenCV/Tess4J) del spike
 * `docs/31-spike-...md` — ver `docs/estado-implementacion/ep-09/`. */
@Component
public class PdfDiagramDetectionAdapter implements DiagramDetectionPort {

  /** Ancho mínimo de imagen aplicado por esta instancia. */
  private final int minImageWidthPx;

  /** Capacidad inicial del texto de interpretación. */
  private static final int INTERPRETATION_INITIAL_CAPACITY = 256;

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(PdfDiagramDetectionAdapter.class);
  /** Firma binaria obligatoria del encabezado de todo PDF. */
  private static final String PDF_HEADER_SIGNATURE = "%PDF-";
  /** Ancho mínimo, en píxeles, para que una imagen se considere una figura de
   * contenido. */
  private static final int MIN_IMAGE_WIDTH_PX = 80;
  /** Posición Y mínima, en la página, para considerar un fragmento de texto
   * como contenido real. */
  private static final float MIN_TEXT_Y_POSITION = 25;
  /** Posición Y máxima, en la página, para considerar un fragmento de texto
   * como contenido real. */
  private static final float MAX_TEXT_Y_POSITION = 800;
  /** Largo mínimo de un fragmento de texto para considerarlo significativo. */
  private static final int MIN_MEANINGFUL_TEXT_LENGTH = 3;
  /** Largo mínimo para que un texto cercano a una imagen se considere un
   * caption. */
  private static final int CAPTION_MIN_LENGTH = 60;
  /** Largo máximo del texto de una entidad detectada en el diagrama. */
  private static final int MAX_ENTITY_TEXT_LENGTH = 50;
  /** Cantidad máxima de párrafos contextuales considerados alrededor de una
   * figura. */
  private static final int MAX_CONTEXTUAL_PARAGRAPHS = 4;
  /** Cantidad máxima de entidades clave listadas en la interpretación. */
  private static final int MAX_KEY_ENTITIES_LISTED = 8;
  /** Cantidad máxima de entidades incluidas en el resultado. */
  private static final int MAX_RESULT_ENTITIES = 10;
  /** Título de respaldo cuando el PDF no declara un epígrafe. */
  private static final String PAGE_FIGURE_PREFIX = "Figura Pág. ";
  /** Palabras que sugieren que un párrafo hace referencia a una figura. */
  private static final Pattern CAPTION_REFERENCE_PATTERN =
      Pattern.compile(
          "(?i)(figura|diagrama|esquema|gráfico|imagen|muestra|observa|arquitectura|componente|estructura)");

  /** Detecta las figuras de contenido genuino en el PDF. */
  private final FigureDetector figureDetector;

  /** Crea el adaptador con el ancho mínimo de figura configurado. */
  public PdfDiagramDetectionAdapter() {
    this.minImageWidthPx = MIN_IMAGE_WIDTH_PX;
    this.figureDetector = new FigureDetector(MIN_IMAGE_WIDTH_PX);
  }

  /** Recorre el PDF y detecta las imágenes de contenido genuino, descartando
   * encabezados/pies repetidos, íconos diminutos y barras decorativas. No hay
   * puntos de extensión pensados para subclases.
   * @param pdfBytes contenido crudo del PDF
   * @return las imágenes/diagramas detectados en el PDF */
  @Override
  public List<ImageDetection> detectImages(byte[] pdfBytes) {
    if (pdfBytes == null
        || pdfBytes.length < PDF_HEADER_SIGNATURE.length()
        || !PDF_HEADER_SIGNATURE.equals(
            new String(pdfBytes, 0, PDF_HEADER_SIGNATURE.length(), StandardCharsets.US_ASCII))) {
      return List.of();
    }
    List<ImageDetection> detected = new ArrayList<>();
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      detected.addAll(figureDetector.detect(document));
    } catch (Exception exception) {
      LOG.warn("Error inspeccionando imágenes en el PDF: {}", exception.getMessage());
    }
    return detected;
  }

  /** Decodifica determinísticamente, sin IA, la estructura de la imagen en
   * {@code targetImageIndex} a partir del texto vectorial cercano de la
   * página. No hay puntos de extensión pensados para subclases.
   * @param pdfBytes contenido crudo del PDF
   * @param targetImageIndex índice, dentro de las imágenes detectadas
   * @return la interpretación del diagrama */
  @Override
  public DiagramDecodeResult decodeDiagram(byte[] pdfBytes, int targetImageIndex) {
    List<ImageDetection> images = detectImages(pdfBytes);
    if (images.isEmpty() || targetImageIndex < 0 || targetImageIndex >= images.size()) {
      return DiagramDecodeResult.vacio(targetImageIndex);
    }

    ImageDetection target = images.get(targetImageIndex);
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      String titleHint =
          target.titleHint() != null ? target.titleHint() : (PAGE_FIGURE_PREFIX + target.pageNumber());
      return analyzePageContentDeterministically(
          document,
          target.pageNumber(),
          targetImageIndex,
          titleHint,
          target.size().width(),
          target.size().height());
    } catch (Exception exception) {
      LOG.error(
          "Error al decodificar imagen de la página {}: {}",
          target.pageNumber(),
          exception.getMessage());
      return DiagramDecodeResult.vacio(targetImageIndex);
    }
  }

  private DiagramDecodeResult analyzePageContentDeterministically(
      PDDocument document,
      int pageNumber,
      int imageIndex,
      String titleHint,
      int imageWidth,
      int imageHeight)
      throws IOException {
    List<SpatialTextExtractor.SpatialTextItem> rawItems =
        SpatialTextExtractor.collect(document, pageNumber);
    if (rawItems.isEmpty()) {
      return DiagramDecodeResult.vacio(imageIndex);
    }

    TextClassification classification = classifyTextItems(rawItems, titleHint);
    List<String> contextualParagraphs = classification.contextualParagraphs();
    List<String> entities = new ArrayList<>(classification.keyEntities());
    StringBuilder interpretacion =
        buildInterpretation(titleHint, pageNumber, imageWidth, imageHeight, contextualParagraphs, entities);
    String mermaidCode = MermaidDiagramBuilder.build(titleHint, entities, contextualParagraphs);
    return new DiagramDecodeResult(
        imageIndex,
        pageNumber,
        new DiagramDecodeResult.DiagramClassification(titleHint, "DIAGRAMA_DOCUMENTO"),
        interpretacion.toString().trim(),
        mermaidCode,
        entities.stream().limit(MAX_RESULT_ENTITIES).collect(Collectors.toList()));
  }

  /** Párrafos de contexto y entidades clave detectados en el texto de la página.
   * @param contextualParagraphs párrafos candidatos a contexto/leyenda
   * @param keyEntities entidades clave mencionadas cerca de la figura */
  private record TextClassification(List<String> contextualParagraphs, Set<String> keyEntities) { }

  /** Clasifica cada fragmento de texto como párrafo de contexto o entidad clave.
   * @param rawItems fragmentos de texto con su posición espacial
   * @param titleHint título de la figura, excluido de las entidades
   * @return los párrafos de contexto y entidades clave detectados */
  private TextClassification classifyTextItems(List<SpatialTextExtractor.SpatialTextItem> rawItems, String titleHint) {
    List<String> contextualParagraphs = new ArrayList<>();
    Set<String> keyEntities = new LinkedHashSet<>();
    for (SpatialTextExtractor.SpatialTextItem item : rawItems) {
      String txt = item.text();
      if (txt.matches("^\\d+$")
          || txt.length() < MIN_MEANINGFUL_TEXT_LENGTH
          || item.y() < MIN_TEXT_Y_POSITION
          || item.y() > MAX_TEXT_Y_POSITION) {
        continue;
      }
      if (txt.length() > CAPTION_MIN_LENGTH || CAPTION_REFERENCE_PATTERN.matcher(txt).find()) {
        if (!contextualParagraphs.contains(txt)) {
          contextualParagraphs.add(txt);
        }
      } else if (txt.length() >= MIN_MEANINGFUL_TEXT_LENGTH
          && txt.length() <= MAX_ENTITY_TEXT_LENGTH
          && !txt.equalsIgnoreCase(titleHint)) {
        keyEntities.add(txt);
      }
    }
    return new TextClassification(contextualParagraphs, keyEntities);
  }

  private StringBuilder buildInterpretation(
      String titleHint,
      int pageNumber,
      int imageWidth,
      int imageHeight,
      List<String> contextualParagraphs,
      List<String> entities) {
    StringBuilder interpretacion = new StringBuilder(INTERPRETATION_INITIAL_CAPACITY * 2);
    interpretacion
        .append("### ")
        .append(titleHint)
        .append("\n\n**Ubicación en el documento:** Página ")
        .append(pageNumber)
        .append(" (Resolución original: ")
        .append(imageWidth)
        .append(" × ")
        .append(imageHeight)
        .append(" px)\n\n#### Contexto y Explicación en el Documento:\n");
    if (!contextualParagraphs.isEmpty()) {
      int count = 0;
      for (String p : contextualParagraphs) {
        if (count >= MAX_CONTEXTUAL_PARAGRAPHS) {
          break;
        }
        count++;
        interpretacion.append("> ").append(p).append("\n\n");
      }
    } else {
      interpretacion
          .append("Figura de estudio identificada en la página ")
          .append(pageNumber)
          .append(". Los conceptos clave asociados se detallan a continuación.\n\n");
    }
    if (!entities.isEmpty()) {
      interpretacion.append("#### Elementos y Conceptos Identificados:\n");
      int entityCount = 0;
      for (String entity : entities) {
        if (entityCount >= MAX_KEY_ENTITIES_LISTED) {
          break;
        }
        entityCount++;
        interpretacion.append("- **").append(entity).append("**\n");
      }
      interpretacion.append('\n');
    }
    return interpretacion;
  }

}
