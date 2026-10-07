package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagQualityReportRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagQualityServiceTest {

  private static final int MIN_CHARS = 100;

  private final RagQualityReportRepository reports = mock(RagQualityReportRepository.class);

  private RagQualityService service(boolean enforce) {
    return new RagQualityService(reports, enforce, MIN_CHARS, 0.05, 0.10);
  }

  @Test
  void persistsAPassingReport() {
    QualityReport report =
        service(true)
            .evaluateAndPersist(
                UUID.randomUUID(), UUID.randomUUID(), "c", 1, List.of(new ExtractedPage(1, "a".repeat(500))));

    assertThat(report.passed()).isTrue();
    verify(reports).save(any());
  }

  @Test
  void rejectsALowQualityMaterialWhenEnforcing() {
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "corto"));

    assertThatThrownBy(
            () ->
                service(true)
                    .evaluateAndPersist(UUID.randomUUID(), UUID.randomUUID(), "c", 1, pages))
        .isInstanceOf(IngestionQualityBelowThresholdException.class)
        // El mensaje del 409 nombra la regla incumplida, no solo las métricas.
        .hasMessageContaining("MIN_CHARS_PER_PAGE");
  }

  @Test
  void namesEveryFailingRuleInTheMessage() {
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "a".repeat(100) + "\u0000".repeat(20)));

    assertThatThrownBy(
            () ->
                service(true)
                    .evaluateAndPersist(UUID.randomUUID(), UUID.randomUUID(), "c", 1, pages))
        .isInstanceOf(IngestionQualityBelowThresholdException.class)
        .hasMessageContaining("MAX_NON_PRINTABLE_RATIO");
  }

  @Test
  void persistsButDoesNotRejectWhenNotEnforcing() {
    QualityReport report =
        service(false)
            .evaluateAndPersist(
                UUID.randomUUID(), UUID.randomUUID(), "c", 1, List.of(new ExtractedPage(1, "corto")));

    assertThat(report.passed()).isFalse();
    verify(reports).save(any());
  }

  @Test
  void latestDelegatesToTheRepository() {
    UUID documentId = UUID.randomUUID();
    service(false).latest(documentId);

    verify(reports).findLatestByDocument(documentId);
    verify(reports, never()).save(any());
  }

  @Test
  void anOcrTruncatedMaterialNamesTheOcrRule() {
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "a".repeat(500)));

    // Pasaría los umbrales numéricos, pero el OCR se cortó: material incompleto.
    assertThatThrownBy(
            () ->
                service(true)
                    .evaluateAndPersistIncomplete(
                        UUID.randomUUID(), UUID.randomUUID(), "c", 1, pages))
        .isInstanceOf(IngestionQualityBelowThresholdException.class)
        .hasMessageContaining("OCR_BUDGET_EXHAUSTED");
  }

  @Test
  void anOcrTruncatedMaterialIsPersistedAsReprobatedWhenNotEnforcing() {
    QualityReport report =
        service(false)
            .evaluateAndPersistIncomplete(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "c",
                1,
                List.of(new ExtractedPage(1, "a".repeat(500))));

    assertThat(report.passed()).isFalse();
    verify(reports).save(any());
  }
}
