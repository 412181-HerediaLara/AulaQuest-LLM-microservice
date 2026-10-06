package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.OffsetDateTime;
import java.util.UUID;

// Reporte de calidad de una ingesta por versión (HU #3989, tarea 3995).
// `evaluatedAt` es el instante de evaluación; queda null en un reporte en
// memoria que todavía no se persistió (HU #4008).
public record QualityReport(
    UUID documentId,
    UUID courseCohortId,
    String contentId,
    int version,
    int pages,
    double charsPerPageAvg,
    double nonPrintableRatio,
    int pagesWithoutText,
    int thresholdValue,
    boolean passed,
    OffsetDateTime evaluatedAt) {

  /** @return el mismo reporte pero reprobado: señala material incompleto, por
   *     ejemplo cuando se agotó el presupuesto de OCR (HU #3989, B1) */
  public QualityReport incomplete() {
    return new QualityReport(
        documentId,
        courseCohortId,
        contentId,
        version,
        pages,
        charsPerPageAvg,
        nonPrintableRatio,
        pagesWithoutText,
        thresholdValue,
        false,
        evaluatedAt);
  }
}
