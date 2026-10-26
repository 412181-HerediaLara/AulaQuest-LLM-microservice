package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagQualityReportPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityThresholds;
import java.util.ArrayList;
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

  /** Regla incumplida cuando el OCR se cortó por presupuesto (HU #3989, B1). */
  static final String OCR_TRUNCATED_RULE = "OCR_BUDGET_EXHAUSTED";

  /** Evaluador determinístico configurado. */
  private final IngestionQualityEvaluator evaluator;
  /** Persistencia de los reportes. */
  private final RagQualityReportPort reports;
  /** Si un material bajo el umbral debe rechazarse. */
  private final boolean enforce;

  /** @param reportsParam repositorio de reportes
   * @param enforceParam si se rechaza un material bajo el umbral
   * @param minCharsPerPageParam caracteres mínimos promedio por página
   * @param maxNonPrintableRatioParam proporción máxima de no imprimibles
   * @param maxPagesWithoutChunksRatioParam proporción máxima de páginas sin texto */
  public RagQualityService(
      RagQualityReportPort reportsParam,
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
    return persist(documentId, courseCohortId, contentId, version, pages, false);
  }

  /** @param documentId documento indexado
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material, o {@code null}
   * @param version versión del material
   * @param pages páginas extraídas, en orden
   * @return el reporte persistido, reprobado por OCR truncado (HU #3989, B1) */
  public QualityReport evaluateAndPersistIncomplete(
      UUID documentId,
      UUID courseCohortId,
      String contentId,
      int version,
      List<ExtractedPage> pages) {
    return persist(documentId, courseCohortId, contentId, version, pages, true);
  }

  private QualityReport persist(
      UUID documentId,
      UUID courseCohortId,
      String contentId,
      int version,
      List<ExtractedPage> pages,
      boolean ocrTruncated) {
    QualityReport evaluated =
        evaluator.evaluate(documentId, courseCohortId, contentId, version, pages);
    QualityReport report = ocrTruncated ? evaluated.incomplete() : evaluated;
    reports.save(report);
    requireAccepted(report, ocrTruncated);
    return report;
  }

  final QualityReport assess(UUID documentId, UUID courseCohortId, String contentId, int version,
      List<ExtractedPage> pages, boolean ocrTruncated) {
    QualityReport evaluated = evaluator.evaluate(documentId, courseCohortId, contentId, version, pages);
    QualityReport report = ocrTruncated ? evaluated.incomplete() : evaluated;
    requireAccepted(report, ocrTruncated);
    return report;
  }

  /** @param report reporte ya evaluado, confirmado en la transacción de la fuente */
  public void save(QualityReport report) {
    reports.save(report);
  }

  private void requireAccepted(QualityReport report, boolean ocrTruncated) {
    if (enforce && !report.passed()) {
      List<String> rules = new ArrayList<>(evaluator.failedRules(report));
      if (ocrTruncated) {
        rules.add(OCR_TRUNCATED_RULE);
      }
      throw new IngestionQualityBelowThresholdException(report, rules);
    }
  }

  /** @param documentId documento a consultar
   * @return el último reporte del documento, si existe */
  public Optional<QualityReport> latest(UUID documentId) {
    return reports.findLatestByDocument(documentId);
  }
}
