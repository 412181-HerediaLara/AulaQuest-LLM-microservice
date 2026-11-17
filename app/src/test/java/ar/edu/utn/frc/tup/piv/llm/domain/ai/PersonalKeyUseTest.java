package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PersonalKeyUseTest {

  @Test
  void onlyTheSupportedFunctionsAdmitAPersonalKey() {
    assertThat(PersonalKeyUse.of(AiCallDomain.GENERATOR, ModelFunction.GENERATOR)).contains(PersonalKeyUse.GENERATOR);
    assertThat(PersonalKeyUse.of(AiCallDomain.TUTOR, ModelFunction.TUTOR)).contains(PersonalKeyUse.TUTOR);
    assertThat(PersonalKeyUse.of(AiCallDomain.ASSISTANT, ModelFunction.CODE_AGENT)).contains(PersonalKeyUse.CODE_AGENT);
    assertThat(PersonalKeyUse.CODE_AGENT.visibleToStudents()).isTrue();
    assertThat(PersonalKeyUse.of(AiCallDomain.AUTHORING, ModelFunction.AUTHORING)).contains(PersonalKeyUse.AUTHORING);
    assertThat(PersonalKeyUse.of(AiCallDomain.PRACTICAL_GRADER, ModelFunction.PRACTICAL_GRADER))
        .contains(PersonalKeyUse.PRACTICAL_GRADER);
    assertThat(PersonalKeyUse.of(AiCallDomain.OPEN_ANSWER_GRADER, ModelFunction.OPEN_ANSWER_GRADER))
        .contains(PersonalKeyUse.OPEN_ANSWER_GRADER);
    assertThat(PersonalKeyUse.of(AiCallDomain.EVALUATOR, ModelFunction.EVALUATOR)).contains(PersonalKeyUse.EVALUATOR);
    for (AiCallDomain system : new AiCallDomain[] {AiCallDomain.RAG, AiCallDomain.MODERATION,
        AiCallDomain.PERSONALIZED_CHALLENGE, AiCallDomain.PLATFORM, AiCallDomain.UNATTRIBUTED}) {
      assertThat(PersonalKeyUse.of(system, ModelFunction.TUTOR)).as(system.name()).isEmpty();
    }
  }

  @Test
  void theTutorClassifierSharesTheTutorDomainButHasItsOwnUse() {
    assertThat(PersonalKeyUse.of(AiCallDomain.TUTOR, ModelFunction.MODERATOR)).contains(PersonalKeyUse.MODERATOR);
    assertThat(PersonalKeyUse.of(AiCallDomain.TUTOR, null)).isEmpty();
    assertThat(PersonalKeyUse.of(AiCallDomain.GENERATOR, ModelFunction.MODERATOR)).isEmpty();
  }

  @Test
  void theEmbeddingIsResolvedByFunctionWhateverTheDomainOfTheCall() {
    for (AiCallDomain domain : AiCallDomain.values()) {
      boolean platform = domain == AiCallDomain.PLATFORM || domain == AiCallDomain.UNATTRIBUTED;
      assertThat(PersonalKeyUse.of(domain, ModelFunction.EMBEDDING)).as(domain.name())
          .isEqualTo(platform ? java.util.Optional.empty() : java.util.Optional.of(PersonalKeyUse.EMBEDDING));
    }
    assertThat(PersonalKeyUse.EMBEDDING.visibleToStudents()).isFalse();
    assertThat(PersonalKeyUse.EMBEDDING.sharedByCourse()).isTrue();
  }

  @Test
  void theFunctionMustMatchTheUseForTheOtherUses() {
    assertThat(PersonalKeyUse.of(null, ModelFunction.TUTOR)).isEmpty();
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      assertThat(PersonalKeyUse.of(use.domain(), use.function())).as(use.name()).contains(use);
    }
  }

  @Test
  void theOpenAnswerGraderThatFallsBackToTheEvaluatorModelUsesTheEvaluatorKey() {
    assertThat(PersonalKeyUse.of(AiCallDomain.OPEN_ANSWER_GRADER, ModelFunction.EVALUATOR))
        .contains(PersonalKeyUse.EVALUATOR);
    assertThat(PersonalKeyUse.of(AiCallDomain.OPEN_ANSWER_GRADER, ModelFunction.OPEN_ANSWER_GRADER))
        .contains(PersonalKeyUse.OPEN_ANSWER_GRADER);
    assertThat(PersonalKeyUse.of(AiCallDomain.PLATFORM, ModelFunction.EVALUATOR)).isEmpty();
  }

  @Test
  void theAgentHasItsOwnUseWhateverFunctionTheCallCarries() {
    assertThat(PersonalKeyUse.of(AiCallDomain.AGENT, ModelFunction.AGENT)).contains(PersonalKeyUse.AGENT);
    assertThat(PersonalKeyUse.of(AiCallDomain.AGENT, ModelFunction.TUTOR)).contains(PersonalKeyUse.AGENT);
  }

  @Test
  void everyUseIsOnePerCourseExceptTheGeneratorWhichIsOnePerTeacher() {
    assertThat(PersonalKeyUse.TUTOR.sharedByCourse()).isTrue();
    assertThat(PersonalKeyUse.GENERATOR.sharedByCourse()).isFalse();
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      assertThat(use.sharedByCourse()).as(use.name()).isEqualTo(use != PersonalKeyUse.GENERATOR);
      assertThat(PersonalKeyUse.parse(use.wire())).isEqualTo(use);
      assertThat(use.domain()).isNotNull();
    }
    assertThat(PersonalKeyUse.TUTOR.function()).isEqualTo(ModelFunction.TUTOR);
    assertThat(PersonalKeyUse.GENERATOR.function()).isEqualTo(ModelFunction.GENERATOR);
  }

  @Test
  void parsesTheRouteValueAndRejectsSystemFunctions() {
    assertThat(PersonalKeyUse.parse(" Tutor ")).isEqualTo(PersonalKeyUse.TUTOR);
    assertThat(PersonalKeyUse.parse("generator").wire()).isEqualTo("generator");
    assertThat(PersonalKeyUse.parse("embedding")).isEqualTo(PersonalKeyUse.EMBEDDING);
    for (String system : new String[] {"social_moderation", "", null}) {
      assertThatThrownBy(() -> PersonalKeyUse.parse(system)).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("no se usa para esta función");
    }
  }

  @Test
  void theGatewayRejectionNamesTheFunctionWithoutKeyData() {
    assertThat(new PersonalKeyNotAllowedException(ModelFunction.EVALUATOR))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("evaluator");
  }
}
