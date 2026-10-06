package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagQualityReportRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityThresholds;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Evalúa y persiste el reporte de calidad de la ingesta (HU #3989, tarea
 * 3995). Con {@code llm.rag.quality.enforce=true}, un material bajo el umbral
 * corta la ingesta con {@link IngestionQualityBelowThresholdException} (409). */
@Service
public class RagQualityService {

  /** Evaluador determinístico configurado. */
  private final IngestionQualityEvaluator evaluator;
  /** Persistencia de los reportes. */
  private final RagQualityReportRepository reports;
  /** Si un material bajo el umbral debe rechazarse. */
  private final boolean enforce;

  /** @param reportsParam repositorio de reportes
   * @param enforceParam si se rechaza un material bajo el umbral
   * @param minCharsPerPageParam caracteres mínimos promedio por página
   * @param maxNonPrintableRatioParam proporción máxima de no imprimibles
   * @param maxPagesWithoutChunksRatioParam proporción máxima de páginas sin texto */
  public RagQualityService(
      RagQualityReportRepository reportsParam,
      @Value("${llm.rag.quality.enforce:false}") boolean enforceParam,
      @Value("${llm.rag.quality.min-chars-per-page:100}") int minCharsPerPageParam,
      @Value("${llm.rag.quality.max-non-printable-ratio:0.05}") double maxNonPrintableRatioParam,
      @Value("${llm.rag.quality.max-pages-without-chunks-ratio:0.10}")
          double maxPagesWithoutChunksRatioParam) {
    this.reports = reportsParam;
    this.enforce = enforceParam;
    this.evaluator =
        new IngestionQualityEvaluator(
            new QualityThresholds(
                minCharsPerPageParam, maxNonPrintableRatioParam, maxPagesWithoutChunksRatioParam));
  }

  /** @param documentId documento indexado
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material, o {@code null}
   * @param version versión del material
   * @param pages páginas extraídas, en orden
   * @return el reporte persistido */
  public QualityReport evaluateAndPersist(
      UUID documentId,
      UUID courseCohortId,
      String contentId,
      int version,
      List<ExtractedPage> pages) {
    QualityReport report =
        evaluator.evaluate(documentId, courseCohortId, contentId, version, pages);
    reports.save(report);
    if (enforce && !report.passed()) {
      throw new IngestionQualityBelowThresholdException(report, evaluator.failedRules(report));
    }
    return report;
  }

  /** @param documentId documento a consultar
   * @return el último reporte del documento, si existe */
  public Optional<QualityReport> latest(UUID documentId) {
    return reports.findLatestByDocument(documentId);
  }
}
