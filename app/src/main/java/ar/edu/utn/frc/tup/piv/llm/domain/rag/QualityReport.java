package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.UUID;

// Reporte de calidad de una ingesta por versión (HU #3989, tarea 3995).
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
    boolean passed) { }
