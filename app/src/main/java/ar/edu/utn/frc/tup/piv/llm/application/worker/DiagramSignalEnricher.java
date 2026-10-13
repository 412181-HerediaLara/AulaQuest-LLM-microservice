package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Marca como diagrama las páginas donde se decodificó uno genuino (HU #3989),
 * para que la clasificación las enrute a visión también en el camino asíncrono.
 * Colaborador de {@link RagIngestionJobWorker}. */
final class DiagramSignalEnricher {

  /** Detector/decodificador determinístico de figuras del PDF. */
  private final DiagramDetectionPort diagramDetector;

  /** @param diagramDetectorParam detector de figuras del PDF */
  DiagramSignalEnricher(DiagramDetectionPort diagramDetectorParam) {
    this.diagramDetector = diagramDetectorParam;
  }

  /** @param pages páginas extraídas, en orden
   * @param bytes contenido del documento
   * @return las páginas con la señal de diagrama aplicada */
  List<ExtractedPage> enrich(List<ExtractedPage> pages, byte[] bytes) {
    Set<Integer> diagramPages = detectDiagramPages(bytes);
    if (diagramPages.isEmpty()) {
      return pages;
    }
    List<ExtractedPage> enriched = new ArrayList<>(pages.size());
    for (ExtractedPage page : pages) {
      enriched.add(markIfDiagram(page, diagramPages));
    }
    return enriched;
  }

  private Set<Integer> detectDiagramPages(byte[] bytes) {
    Set<Integer> diagramPages = new HashSet<>();
    List<ImageDetection> images;
    try {
      images = diagramDetector.detectImages(bytes);
    } catch (RuntimeException ignored) {
      return diagramPages;
    }
    for (ImageDetection image : images) {
      try {
        DiagramDecodeResult decoded = diagramDetector.decodeDiagram(bytes, image.imageIndex());
        if (!DiagramDecodeResult.TIPO_DESCONOCIDO.equalsIgnoreCase(
            decoded.classification().tipoDiagrama())) {
          diagramPages.add(decoded.pageNumber());
        }
      } catch (RuntimeException ignored) {
        // Una imagen no decodificable no invalida la página.
      }
    }
    return diagramPages;
  }

  private static ExtractedPage markIfDiagram(ExtractedPage page, Set<Integer> diagramPages) {
    if (!diagramPages.contains(page.pageNumber())) {
      return page;
    }
    PageSignals signals = page.signals();
    return new ExtractedPage(
        page.pageNumber(),
        page.text(),
        new PageSignals(signals.imageAreaRatio(), signals.hasTables(), true));
  }
}
