package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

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
        .isInstanceOfSatisfying(CodedException.class,
        error -> {
          assertCoded(error, "VERIFICATION_NOT_FOUND", HttpStatus.NOT_FOUND);
          assertThat(error.params())
              .containsEntry("courseCohortId", course).containsEntry("verificationId", verificationId);
        });
  }

  private static void assertCoded(CodedException error, String code, HttpStatus status) {
    assertThat(error.code()).isEqualTo(code);
    assertThat(LlmErrorCode.statusOf(error)).isEqualTo(status);
  }
}
