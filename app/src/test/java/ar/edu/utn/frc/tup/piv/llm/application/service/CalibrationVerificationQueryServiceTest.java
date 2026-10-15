package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationQueryServiceTest {
  private final VerificationRepository repository = mock(VerificationRepository.class);
  private final CalibrationVerificationQueryService service =
      new CalibrationVerificationQueryService(repository);

  @Test
  void returnsCourseScopedVerificationDetails() {
    UUID course = UUID.randomUUID();
    UUID verificationId = UUID.randomUUID();
    var details = mock(VerificationRepository.VerificationDetails.class);
    when(repository.findVerificationDetails(course, verificationId)).thenReturn(Optional.of(details));

    assertThat(service.get(course, verificationId)).isSameAs(details);
  }

  @Test
  void rejectsVerificationOutsideTheCourse() {
    UUID course = UUID.randomUUID();
    UUID verificationId = UUID.randomUUID();
    when(repository.findVerificationDetails(course, verificationId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.get(course, verificationId))
        .isInstanceOf(IllegalStateException.class).hasMessage("VERIFICATION_NOT_FOUND");
  }
}
