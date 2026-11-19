package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Detail;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Cada motivo de corte sale con el código del catálogo que el front interpreta. */
class FunctionUnavailableExceptionTest {
  private static final Instant LATER = Instant.parse("2026-12-01T00:00:00Z");

  private static Decision unavailable(Reason reason, ModelFunction dependency, Instant retryAfter) {
    return Decision.of(Status.UNAVAILABLE, Source.NONE, Source.NONE, reason, new Outcome(FunctionMode.ORGANIZATION,
        Optional.empty(), retryAfter, new FunctionAvailabilityResolver.Chosen(Optional.empty(), Optional.empty(),
            Optional.empty()), new Detail(dependency, null, true)));
  }

  @ParameterizedTest
  @CsvSource({
      "FUNCTION_OFF,LLM_FUNCTION_OFF",
      "REQUIRES_TEACHER_KEY,LLM_FUNCTION_REQUIRES_TEACHER_KEY",
      "KEY_SUSPENDED,LLM_TEACHER_KEY_UNAVAILABLE",
      "KEY_NO_BALANCE,LLM_TEACHER_KEY_UNAVAILABLE",
      "STUDENT_CAP,LLM_TEACHER_KEY_STUDENT_CAP_REACHED",
      "FALLBACK_CAP,LLM_FALLBACK_CAP_REACHED",
      "DEPENDENCY,LLM_FUNCTION_DEPENDENCY_UNAVAILABLE"})
  void eachReasonMapsToItsCatalogCode(Reason reason, String code) {
    var failure = FunctionUnavailableException.of(unavailable(reason, null, null));

    assertThat(failure.code()).isEqualTo(code);
    assertThat(failure.params()).doesNotContainKey("retryAfter");
  }

  @Test
  void offDetailIdentifiesThePolicyOrigin() {
    var global = unavailable(Reason.FUNCTION_OFF, null, null);
    var outcome = global.outcome();
    var course = Decision.of(global.status(), global.primary(), global.secondary(), global.reason(),
        new Outcome(outcome.effectiveMode(), outcome.pending(), outcome.retryAfter(), outcome.chosen(),
            new Detail(null, null, true, null, true)));
    assertThat(FunctionUnavailableException.of(global).getMessage()).contains("organización");
    assertThat(FunctionUnavailableException.of(course).getMessage()).contains("curso");
    assertThat(FunctionUnavailableException.of(course).code()).isEqualTo(CatalogCodes.LLM_FUNCTION_OFF);
  }

  @Test
  void retryAfterAndTheMissingDependencyTravelInTheParams() {
    var failure = FunctionUnavailableException.of(unavailable(Reason.DEPENDENCY, ModelFunction.MODERATOR, LATER));

    assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_DEPENDENCY_UNAVAILABLE);
    assertThat(failure.params()).containsEntry("dependency", "MODERATOR").containsEntry("retryAfter", LATER.toString());
  }

  @Test
  void aKeyThatFailedTheCallAndTheFullCapHaveTheirOwnFactories() {
    assertThat(FunctionUnavailableException.teacherKeyFailed().code())
        .isEqualTo(CatalogCodes.LLM_TEACHER_KEY_UNAVAILABLE);
    var cap = FunctionUnavailableException.fallbackCapReached(LATER);
    assertThat(cap.code()).isEqualTo(CatalogCodes.LLM_FALLBACK_CAP_REACHED);
    assertThat(cap.params()).containsEntry("retryAfter", LATER.toString());
    assertThat(FunctionUnavailableException.fallbackCapReached(null).params()).isEmpty();
  }
}
