package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import java.util.Optional;
import java.util.UUID;

/** Persists and reads ingestion quality reports. */
public interface RagQualityReportPort {
  /** @param report evaluated quality report */
  void save(QualityReport report);

  /** @param documentId indexed document
   * @return most recent report when present
   */
  Optional<QualityReport> findLatestByDocument(UUID documentId);
}
