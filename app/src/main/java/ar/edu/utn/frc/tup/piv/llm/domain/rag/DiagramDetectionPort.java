package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Detección/decodificación determinística (sin IA) de imágenes y diagramas
 * dentro de un PDF. Aísla la heurística de bounding boxes + PDFBox de
 * `application`, mismo criterio que {@link DocumentExtractionPort}. */
public interface DiagramDetectionPort {
  /** @param pdfBytes contenido crudo del PDF
   * @return las imágenes/diagramas detectados en el PDF */
  List<ImageDetection> detectImages(byte[] pdfBytes);

  /** @param pdfBytes contenido crudo del PDF
   * @param imageIndex índice, dentro del PDF, de la imagen a decodificar
   * @return la interpretación del diagrama detectado en esa imagen */
  DiagramDecodeResult decodeDiagram(byte[] pdfBytes, int imageIndex);
}
