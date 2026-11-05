package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RagMaterialVersionGuardTest {
  private RagMaterialDocumentPort documents;
  private RagMaterialVersionGuard guard;
  private final UUID cohort = UUID.randomUUID();
  private final String materialId = "mat-test-1";

  @BeforeEach
  void setUp() {
    documents = mock(RagMaterialDocumentPort.class);
    guard = new RagMaterialVersionGuard(documents);
  }

  @Test
  void publishedEventIsAllowedWhenNoActiveVersionExists() {
    when(documents.ownedActiveVersion(cohort, materialId)).thenReturn(Optional.empty());

    assertThat(guard.isPublicationOutdated(cohort, materialId, 1)).isFalse();
    assertThat(guard.isPublicationOutdated(cohort, materialId, 2)).isFalse();
  }

  @Test
  void publishedEventIsOutdatedWhenVersionIsLowerOrEqualToActive() {
    when(documents.ownedActiveVersion(cohort, materialId)).thenReturn(Optional.of(2));

    // Versión 1 y 2 son obsoletas si la 2 ya está activa
    assertThat(guard.isPublicationOutdated(cohort, materialId, 1)).isTrue();
    assertThat(guard.isPublicationOutdated(cohort, materialId, 2)).isTrue();

    // Versión 3 es permitida (Shadow Indexing N+1)
    assertThat(guard.isPublicationOutdated(cohort, materialId, 3)).isFalse();
  }

  @Test
  void retiredEventIsAllowedWhenVersionMatchesOrExceedsActive() {
    when(documents.ownedActiveVersion(cohort, materialId)).thenReturn(Optional.of(2));

    // Retirar versión 2 (la activa) o superior es permitido
    assertThat(guard.isRetirementOutdated(cohort, materialId, 2)).isFalse();
    assertThat(guard.isRetirementOutdated(cohort, materialId, 3)).isFalse();
  }

  @Test
  void retiredEventIsOutdatedWhenVersionIsStrictlyLowerThanActive() {
    when(documents.ownedActiveVersion(cohort, materialId)).thenReturn(Optional.of(2));

    // Un evento retrasado para retirar versión 1 no debe retirar la versión 2 activa
    assertThat(guard.isRetirementOutdated(cohort, materialId, 1)).isTrue();
  }

  @Test
  void nullSafety() {
    assertThat(guard.isPublicationOutdated(null, null, 1)).isFalse();
    assertThat(guard.isRetirementOutdated(null, null, 1)).isFalse();
  }
}
