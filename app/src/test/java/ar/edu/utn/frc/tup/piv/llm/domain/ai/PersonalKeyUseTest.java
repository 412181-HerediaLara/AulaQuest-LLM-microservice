package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PersonalKeyUseTest {

  @Test
  void onlyTheGeneratorAndTheStudentTutorAdmitAPersonalKey() {
    assertThat(PersonalKeyUse.of(AiCallDomain.GENERATOR)).contains(PersonalKeyUse.GENERATOR);
    assertThat(PersonalKeyUse.of(AiCallDomain.TUTOR)).contains(PersonalKeyUse.TUTOR);
    for (AiCallDomain system : new AiCallDomain[] {AiCallDomain.AGENT, AiCallDomain.RAG, AiCallDomain.MODERATION,
        AiCallDomain.EVALUATOR, AiCallDomain.OPEN_ANSWER_GRADER, AiCallDomain.PERSONALIZED_CHALLENGE,
        AiCallDomain.PLATFORM, AiCallDomain.UNATTRIBUTED}) {
      assertThat(PersonalKeyUse.of(system)).as(system.name()).isEmpty();
    }
  }

  @Test
  void theTutorIsOnePerCourseAndTheGeneratorOnePerTeacher() {
    assertThat(PersonalKeyUse.TUTOR.sharedByCourse()).isTrue();
    assertThat(PersonalKeyUse.GENERATOR.sharedByCourse()).isFalse();
    assertThat(PersonalKeyUse.TUTOR.function()).isEqualTo(ModelFunction.TUTOR);
    assertThat(PersonalKeyUse.GENERATOR.function()).isEqualTo(ModelFunction.GENERATOR);
  }

  @Test
  void parsesTheRouteValueAndRejectsSystemFunctions() {
    assertThat(PersonalKeyUse.parse(" Tutor ")).isEqualTo(PersonalKeyUse.TUTOR);
    assertThat(PersonalKeyUse.parse("generator").wire()).isEqualTo("generator");
    for (String system : new String[] {"evaluator", "moderator", "embedding", "", null}) {
      assertThatThrownBy(() -> PersonalKeyUse.parse(system)).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("generador y el tutor");
    }
  }

  @Test
  void theGatewayRejectionNamesTheFunctionWithoutKeyData() {
    assertThat(new PersonalKeyNotAllowedException(ModelFunction.EVALUATOR))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("evaluator");
  }
}
