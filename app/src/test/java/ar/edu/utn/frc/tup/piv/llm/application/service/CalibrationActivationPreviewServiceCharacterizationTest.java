package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationActivationPreviewServiceCharacterizationTest {
  @Test
  void forwardsExactIdsAndReturnsRepositoryPreviewWithoutTransformation() {
    var repository = mock(ChallengeCalibrationAssignmentRepository.class);
    var service = new CalibrationActivationPreviewService(repository);
    UUID courseId = UUID.randomUUID();
    UUID nextCalibrationId = UUID.randomUUID();
    CalibrationMigrationPreview repositoryPreview =
        new CalibrationMigrationPreview(List.of(UUID.randomUUID()), List.of(UUID.randomUUID()));
    when(repository.preview(courseId, nextCalibrationId)).thenReturn(repositoryPreview);

    CalibrationMigrationPreview result = service.preview(courseId, nextCalibrationId);

    verify(repository).preview(courseId, nextCalibrationId);
    assertThat(result).isSameAs(repositoryPreview);
  }
}
