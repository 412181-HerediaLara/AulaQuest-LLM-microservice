package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationActivationPreviewServiceTest {
  @Test
  void delegatesToTheAssignmentRepository() {
    var repository = mock(ChallengeCalibrationAssignmentRepository.class);
    var service = new CalibrationActivationPreviewService(repository);
    UUID course = UUID.randomUUID(), next = UUID.randomUUID();
    UUID migrable = UUID.randomUUID(), locked = UUID.randomUUID();
    when(repository.preview(course, next))
        .thenReturn(new CalibrationMigrationPreview(List.of(migrable), List.of(locked)));

    var preview = service.preview(course, next);

    assertThat(preview.migrable()).containsExactly(migrable);
    assertThat(preview.locked()).containsExactly(locked);
  }

  @Test
  void theEffectOfTheCandidateRunComesFromTheMetricsWhenTheyAreAvailable() {
    var service = new CalibrationActivationPreviewService(mock(ChallengeCalibrationAssignmentRepository.class));
    UUID next = UUID.randomUUID();
    assertThat(service.effect(next)).isEmpty();

    var metrics = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort.class);
    var effect = ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.compare(
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(java.math.BigDecimal.TEN, null),
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(java.math.BigDecimal.ONE, null));
    when(metrics.findEffect(next)).thenReturn(java.util.Optional.of(effect));
    service.setMetrics(metrics);

    assertThat(service.effect(next)).contains(effect);
    assertThat(effect.verdict()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Verdict.ALEJA);
  }
}
