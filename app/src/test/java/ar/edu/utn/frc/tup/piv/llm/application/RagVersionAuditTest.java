package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** #3986 — cada activación y retiro deja su transición auditada con el actor. */
class RagVersionAuditTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final RagVersionAuditPort.Actor TEACHER =
      new RagVersionAuditPort.Actor(UUID.randomUUID(), "req-1", "00-trace-01");

  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final RagVersionAuditPort audit = mock(RagVersionAuditPort.class);
  private final RagVersionActivationService service =
      new RagVersionActivationService(documents, mock(RagQueryGuardrail.class), audit);

  private static RagDocument version(UUID id, int version, boolean active) {
    return new RagDocument(
        new RagDocument.Identity(id, COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("m.pdf", 10, 1, 3, "preview", "FILE", version, "cnt-1"),
        new RagDocument.Lifecycle(active));
  }

  private List<RagVersionAuditPort.Transition> recorded(int expected) {
    ArgumentCaptor<RagVersionAuditPort.Transition> captor =
        ArgumentCaptor.forClass(RagVersionAuditPort.Transition.class);
    verify(audit, times(expected)).record(captor.capture());
    return captor.getAllValues();
  }

  @Test
  @DisplayName("Activar audita la versión reemplazada (active→ready) y la nueva (ready→active)")
  void activationAuditsBothVersions() {
    UUID v1 = UUID.randomUUID();
    UUID v2 = UUID.randomUUID();
    when(documents.findById(v2)).thenReturn(Optional.of(version(v2, 2, false)));
    when(documents.findActiveByContent(COHORT, "cnt-1")).thenReturn(List.of(version(v1, 1, true)));
    when(documents.activate(COHORT, v2)).thenReturn(version(v2, 2, true));

    service.activate(v2, COHORT, TEACHER);

    List<RagVersionAuditPort.Transition> transitions = recorded(2);
    assertThat(transitions.get(0).version().documentId()).isEqualTo(v1);
    assertThat(transitions.get(0).from()).isEqualTo(MaterialVersionState.ACTIVE);
    assertThat(transitions.get(0).to()).isEqualTo(MaterialVersionState.READY);
    assertThat(transitions.get(0).reason()).isEqualTo("Reemplazada por la versión 2");
    assertThat(transitions.get(1).version().documentId()).isEqualTo(v2);
    assertThat(transitions.get(1).from()).isEqualTo(MaterialVersionState.READY);
    assertThat(transitions.get(1).to()).isEqualTo(MaterialVersionState.ACTIVE);
    assertThat(transitions.get(1).actor()).isEqualTo(TEACHER);
    assertThat(transitions.get(1).version().contentId()).isEqualTo("cnt-1");
    assertThat(transitions.get(1).version().version()).isEqualTo(2);
  }

  @Test
  @DisplayName("Reactivar la versión que ya está activa no deja una transición nueva")
  void reactivatingTheActiveVersionIsNotAudited() {
    UUID v1 = UUID.randomUUID();
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, 1, true)));
    when(documents.findActiveByContent(COHORT, "cnt-1")).thenReturn(List.of(version(v1, 1, true)));
    when(documents.activate(COHORT, v1)).thenReturn(version(v1, 1, true));

    service.activate(v1, COHORT, TEACHER);

    verify(audit, never()).record(any());
  }

  @Test
  @DisplayName("Retirar audita el estado de origen real con el motivo pedido")
  void retirementIsAuditedFromItsRealState() {
    UUID v1 = UUID.randomUUID();
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, 1, true)));

    service.retire(v1, COHORT, TEACHER, "Retirada por el docente");

    RagVersionAuditPort.Transition transition = recorded(1).get(0);
    assertThat(transition.from()).isEqualTo(MaterialVersionState.ACTIVE);
    assertThat(transition.to()).isEqualTo(MaterialVersionState.RETIRED);
    assertThat(transition.reason()).isEqualTo("Retirada por el docente");
    assertThat(transition.actor()).isEqualTo(TEACHER);
  }

  @Test
  @DisplayName("Retirar una versión lista (nunca activada) audita ready→retired")
  void retiringAReadyVersionIsAuditedFromReady() {
    UUID v2 = UUID.randomUUID();
    when(documents.findById(v2)).thenReturn(Optional.of(version(v2, 2, false)));

    service.retire(v2, COHORT, TEACHER, "Retirada por el docente");

    assertThat(recorded(1).get(0).from()).isEqualTo(MaterialVersionState.READY);
  }

  @Test
  @DisplayName("Volver a retirar una versión ya retirada no duplica la auditoría")
  void retiringTwiceIsAuditedOnce() {
    UUID v1 = UUID.randomUUID();
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, 1, false)));
    when(documents.isRetired(v1)).thenReturn(true);

    service.retire(v1, COHORT, TEACHER, "Retirada por el docente");

    verify(audit, never()).record(any());
    verify(documents).retire(v1);
  }

  @Test
  @DisplayName("Sin puerto de auditoría (constructor de Lara) activar y retirar siguen igual")
  void withoutAuditTheServiceBehavesAsBefore() {
    var plain = new RagVersionActivationService(documents, mock(RagQueryGuardrail.class));
    UUID v2 = UUID.randomUUID();
    when(documents.findById(v2)).thenReturn(Optional.of(version(v2, 2, false)));
    when(documents.activate(COHORT, v2)).thenReturn(version(v2, 2, true));

    assertThat(plain.activate(v2, COHORT).active()).isTrue();
    assertThat(plain.retire(v2, COHORT).active()).isFalse();
  }

  @Test
  @DisplayName("#3984: activar una versión retirada es una transición inválida y no toca la base")
  void activatingARetiredVersionIsRejectedByTheStateMachine() {
    UUID v1 = UUID.randomUUID();
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, 1, false)));
    when(documents.isRetired(v1)).thenReturn(true);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.activate(v1, COHORT, TEACHER))
        .isInstanceOf(
            ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidMaterialVersionTransitionException.class)
        .hasMessageContaining("RETIRED -> ACTIVE");
    verify(documents, never()).activate(any(), any());
    verify(audit, never()).record(any());
  }

  @Test
  @DisplayName("#3984: si otra activación del material gana la carrera, responde 409 y no audita")
  void aConcurrentActivationOfTheSameMaterialIsAConflict() {
    UUID v2 = UUID.randomUUID();
    when(documents.findById(v2)).thenReturn(Optional.of(version(v2, 2, false)));
    var collision = new org.springframework.dao.DuplicateKeyException("rag_documents_one_active_version_idx");
    when(documents.activate(COHORT, v2)).thenThrow(collision);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.activate(v2, COHORT, TEACHER))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException.class)
        .hasCause(collision);
    verify(audit, never()).record(any());
  }

  /** Julieta, PR #103: retirar todo un material purga la caché de la cohorte una vez. */
  @Test
  void retiringSeveralVersionsAuditsEachAndPurgesTheCohortOnce() {
    RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
    var bulk = new RagVersionActivationService(documents, guardrail, audit);
    RagDocument v1 = version(UUID.randomUUID(), 1, false);
    RagDocument v2 = version(UUID.randomUUID(), 2, true);
    when(documents.findById(v1.id())).thenReturn(Optional.of(v1));
    when(documents.findById(v2.id())).thenReturn(Optional.of(v2));

    assertThat(bulk.retireAll(List.of(v1, v2), COHORT, TEACHER, "Baja")).isEqualTo(2);

    assertThat(recorded(2)).extracting(RagVersionAuditPort.Transition::to)
        .containsOnly(MaterialVersionState.RETIRED);
    verify(documents).retire(v1.id());
    verify(documents).retire(v2.id());
    verify(guardrail, times(1)).invalidateCohort(COHORT);
  }

  @Test
  void retiringNoVersionsDoesNotPurgeTheCache() {
    RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
    var bulk = new RagVersionActivationService(documents, guardrail, audit);

    assertThat(bulk.retireAll(List.of(), COHORT, TEACHER, "Baja")).isZero();

    verify(guardrail, never()).invalidateCohort(any());
  }
}
