package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import org.junit.jupiter.api.Test;

class StudentKeyFailureTest {
  private static ProviderException failure(String code, ProviderFailure metadata) {
    return new ProviderException(code, "texto del proveedor", null, metadata);
  }

  @Test
  void deniedAccessIsAnInvalidKey() {
    assertThat(StudentKeyFailure.of(failure("PROVIDER_HTTP_401", ProviderFailure.http(401))))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_INVALID);
    assertThat(StudentKeyFailure.of(failure("PROVIDER_AUTHENTICATION_FAILED", ProviderFailure.UNKNOWN)))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_INVALID);
    assertThat(StudentKeyFailure.of(failure("INVALID_CREDENTIAL", ProviderFailure.UNKNOWN)))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_INVALID);
  }

  @Test
  void capacityLimitsAreAQuotaProblem() {
    assertThat(StudentKeyFailure.of(failure("PROVIDER_HTTP_429", ProviderFailure.http(429))))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_QUOTA);
    assertThat(StudentKeyFailure.of(failure("PROVIDER_HTTP_429", ProviderFailure.UNKNOWN)))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_QUOTA);
    assertThat(StudentKeyFailure.of(failure("X", new ProviderFailure(ProviderFailureCategory.UNKNOWN, null, true))))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_QUOTA);
  }

  @Test
  void anythingElseIsAGenericFailure() {
    assertThat(StudentKeyFailure.of(failure("TIMEOUT", ProviderFailure.of(ProviderFailureCategory.TIMEOUT))))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_FAILED);
    assertThat(StudentKeyFailure.of(failure("PROVIDER_HTTP_500", ProviderFailure.http(500))))
        .isEqualTo(StudentKeyFailure.STUDENT_KEY_FAILED);
  }

  @Test
  void changedAndSuspendedFailuresRetainTheirReason() {
    for (var failure : new StudentKeyFailure[] {
        StudentKeyFailure.STUDENT_KEY_CHANGED, StudentKeyFailure.STUDENT_KEY_SUSPENDED}) {
      var rejected = StudentKeyException.rejected(failure);
      var inTurn = StudentKeyException.inTurn(failure, NextTurnSource.NONE, java.util.List.of());
      assertThat(rejected.reason()).isEqualTo(failure.name());
      assertThat(inTurn.reason()).isEqualTo(failure.name());
      assertThat(inTurn.httpStatus()).isEqualTo(424);
    }
  }

  @Test
  void theExceptionCarriesTheReasonAndAFixedDetail() {
    var rejected = StudentKeyException.rejected(StudentKeyFailure.STUDENT_KEY_QUOTA);
    var consent = StudentKeyException.consentRequired();

    assertThat(rejected.reason()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(rejected.code()).isEqualTo("LLM_STUDENT_KEY");
    assertThat(rejected.httpStatus()).isEqualTo(424);
    assertThat(consent.reason()).isEqualTo(StudentKeyException.CONSENT_REQUIRED);
    assertThat(consent.httpStatus()).isEqualTo(422);
  }
}
