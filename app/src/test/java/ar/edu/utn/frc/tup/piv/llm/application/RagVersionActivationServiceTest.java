package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialMetricContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Activación/retiro atómico de versiones de material (HU #4008, tareas #4604 y #4664). */
class RagVersionActivationServiceTest {
  private final RagVersionActivationPort documents = mock(RagVersionActivationPort.class);
  private final RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
  private final RagVersionActivationService service =
      new RagVersionActivationService(documents, guardrail);

  private RagDocument document(UUID id, UUID cohort, int chunkCount) {
    return new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("doc.pdf", 100, 1, chunkCount, "preview"),
        new RagDocument.Lifecycle(false));
  }

  private RagDocument activeDocument(UUID id, UUID cohort, int chunkCount) {
    RagDocument base = document(id, cohort, chunkCount);
    return new RagDocument(base.identity(), base.metadata(), new RagDocument.Lifecycle(true));
  }

  @Test
  void activateValidDocument_switchesVersionAndInvalidatesCache() {
    UUID cohort = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    // El repositorio devuelve el documento releído ya activo (S6).
    when(documents.activate(cohort, id)).thenReturn(activeDocument(id, cohort, 3));

    RagDocument result = service.activate(id, cohort);

    assertThat(result.active()).isTrue();
    assertThat(result.id()).isEqualTo(id);
    verify(documents).activate(cohort, id);
    verify(guardrail).invalidateCohort(cohort);
  }

  @Test
  void activateRejectsNullArguments() {
    UUID id = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();

    assertThatThrownBy(() -> service.activate(null, cohort))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.activate(id, null))
        .isInstanceOf(IllegalArgumentException.class);

    verify(documents, never()).activate(any(), any());
    verify(guardrail, never()).invalidateCohort(any());
  }

  @Test
  void activatePropagatesTheRejectionForAnEmptyDocument() {
    UUID cohort = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    // La validación de fragmentos vive en el repositorio (S5): la fuente de
    // verdad es una sola.
    when(documents.activate(cohort, id))
        .thenThrow(new RagDocumentActivationException("El documento no tiene fragmentos indexados"));

    assertThatThrownBy(() -> service.activate(id, cohort))
        .isInstanceOf(RagDocumentActivationException.class)
        .hasMessageContaining("fragmentos");

    verify(guardrail, never()).invalidateCohort(any());
  }

  @Test
  void activateTreatsADocumentOfAnotherCohortAsNotFound() {
    UUID id = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();
    // Coherencia 404 con retire: la pertenencia la valida el repositorio (S5).
    when(documents.activate(cohort, id)).thenThrow(new RagDocumentNotFoundException(id));

    assertThatThrownBy(() -> service.activate(id, cohort))
        .isInstanceOf(RagDocumentNotFoundException.class);

    verify(guardrail, never()).invalidateCohort(any());
  }

  @Test
  void activateThrowsNotFoundWhenTheDocumentDoesNotExist() {
    UUID id = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();
    when(documents.activate(cohort, id)).thenThrow(new RagDocumentNotFoundException(id));

    assertThatThrownBy(() -> service.activate(id, cohort))
        .isInstanceOf(RagDocumentNotFoundException.class);

    verify(guardrail, never()).invalidateCohort(any());
  }

  @Test
  void retireDeactivatesAndInvalidatesTheCohortsCache() {
    UUID cohort = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    when(documents.findById(id)).thenReturn(Optional.of(document(id, cohort, 3)));

    RagDocument result = service.retire(id, cohort);

    assertThat(result.active()).isFalse();
    verify(documents).retire(id);
    verify(guardrail).invalidateCohort(cohort);
  }

  @Test
  void retireTreatsADocumentOfAnotherCohortAsNotFound() {
    UUID id = UUID.randomUUID();
    when(documents.findById(id)).thenReturn(Optional.of(document(id, UUID.randomUUID(), 1)));

    assertThatThrownBy(() -> service.retire(id, UUID.randomUUID()))
        .isInstanceOf(RagDocumentNotFoundException.class);

    verify(documents, never()).retire(any());
    verify(guardrail, never()).invalidateCohort(any());
  }

  @Test
  void retireThrowsNotFoundWhenTheDocumentDoesNotExist() {
    UUID id = UUID.randomUUID();
    when(documents.findById(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.retire(id, UUID.randomUUID()))
        .isInstanceOf(RagDocumentNotFoundException.class)
        .hasMessageContaining(id.toString());

    verify(documents, never()).retire(any());
  }

  @Test
  void retireIsIdempotentForAnAlreadyRetiredDocument() {
    UUID cohort = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    RagDocument alreadyRetired = document(id, cohort, 3).retire();
    when(documents.findById(id)).thenReturn(Optional.of(alreadyRetired));

    RagDocument result = service.retire(id, cohort);

    assertThat(result.active()).isFalse();
    // El retiro marca retired_at SIEMPRE, aún si ya estaba inactivo (A2 PR #81).
    verify(documents).retire(id);
    verify(guardrail).invalidateCohort(cohort);
  }

  private RagDocument versionedDocument(
      UUID id, UUID cohort, String contentId, int version, boolean active) {
    return new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("doc.pdf", 100, 1, 3, "preview", "FILE", version, contentId),
        new RagDocument.Lifecycle(active));
  }

  @Test
  void retireForgetsTheMaterialVersionMetricsOfTheRetiredVersion() {
    UUID cohort = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    when(documents.findById(id))
        .thenReturn(Optional.of(versionedDocument(id, cohort, "material-9", 2, true)));
    RagMetrics metrics = mock(RagMetrics.class);
    RagVersionActivationService withMetrics =
        new RagVersionActivationService(documents, guardrail, null, metrics);

    withMetrics.retire(id, cohort);

    verify(metrics).forgetMaterialVersion(new RagMaterialMetricContext("material-9", 2));
  }

  @Test
  void activatingAReadyVersionForgetsTheReplacedVersionsMetrics() {
    UUID cohort = UUID.randomUUID();
    UUID readyId = UUID.randomUUID();
    UUID previousId = UUID.randomUUID();
    RagDocument ready = versionedDocument(readyId, cohort, "material-9", 2, false);
    RagDocument previous = versionedDocument(previousId, cohort, "material-9", 1, true);
    when(documents.findById(readyId)).thenReturn(Optional.of(ready));
    when(documents.findActiveByContent(cohort, "material-9")).thenReturn(List.of(previous));
    when(documents.activate(cohort, readyId))
        .thenReturn(versionedDocument(readyId, cohort, "material-9", 2, true));
    RagMetrics metrics = mock(RagMetrics.class);
    RagVersionActivationService withMetrics =
        new RagVersionActivationService(documents, guardrail, null, metrics);

    withMetrics.activate(readyId, cohort);

    verify(metrics).forgetMaterialVersion(new RagMaterialMetricContext("material-9", 1));
  }
}
