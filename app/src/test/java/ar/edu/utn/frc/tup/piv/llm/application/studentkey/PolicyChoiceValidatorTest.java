package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PolicyChoiceValidatorTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  private final PolicyChoiceValidator validator = new PolicyChoiceValidator(new StudentKeyCatalog("openai,gemini",
      "byok-v1", FakeByokModels.openAiAndGemini(), false, StudentKeySettingsFixtures.allOn()));

  @Test
  void tutorFunctionIsRejected() {
    assertThatThrownBy(() -> validator.require(ORG, List.of(new ModelChoice("openai", "tutor", DEPLOYMENT))))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.errors()).extracting(error -> error.get("code"))
              .contains(ByokModelService.TUTOR_NOT_ALLOWED);
          assertThat(failure.errors()).extracting(error -> error.get("field")).contains("models");
          assertThat(failure.getMessage()).isEqualTo("El tutor socrático no usa keys de alumnos.");
        });
  }
}
