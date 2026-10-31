package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorUnavailability.Cause;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TutorUnavailabilityTest {

  @Test
  void aModelThatDoesNotAnswerInTimeIsATimeout() {
    assertThat(TutorUnavailability.causeOf(new ModelTimeoutException("t"))).isEqualTo(Cause.TIMEOUT);
    assertThat(TutorUnavailability.causeOf(
        new ModelUnavailableException("x", new ModelTimeoutException("t")))).isEqualTo(Cause.TIMEOUT);
  }

  @Test
  void quotaBudgetAndProviderLimitsAreCapacity() {
    assertThat(TutorUnavailability.causeOf(
        new BudgetExceededException(ModelFunction.TUTOR, "sin presupuesto")))
        .isEqualTo(Cause.CAPACITY);
    var limited = new ProviderException("PROVIDER_RATE_LIMITED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED));
    assertThat(TutorUnavailability.causeOf(limited)).isEqualTo(Cause.CAPACITY);
    assertThat(TutorUnavailability.causeOf(new ModelUnavailableException("x", limited)))
        .isEqualTo(Cause.CAPACITY);
  }

  @Test
  void anythingElseIsAProviderProblem() {
    assertThat(TutorUnavailability.causeOf(new ProviderUnavailableException("sin candidato")))
        .isEqualTo(Cause.PROVIDER);
    assertThat(TutorUnavailability.causeOf(new ProviderException("PROVIDER_INVOCATION_FAILED", "safe",
        null, ProviderFailure.http(503)))).isEqualTo(Cause.PROVIDER);
  }

  @Test
  void eachCauseHasItsOwnStudentMessageInBothLanguages() {
    assertThat(TutorUnavailability.studentMessage(Cause.TIMEOUT, "es")).startsWith("El tutor tardó demasiado");
    assertThat(TutorUnavailability.studentMessage(Cause.TIMEOUT, "EN")).startsWith("The tutor took too long");
    assertThat(TutorUnavailability.studentMessage(Cause.CAPACITY, null)).startsWith("Se agotó el cupo");
    assertThat(TutorUnavailability.studentMessage(Cause.CAPACITY, "en")).contains("usage limit");
    assertThat(TutorUnavailability.studentMessage(Cause.PROVIDER, "fr")).startsWith("El tutor tuvo un problema");
    assertThat(TutorUnavailability.studentMessage(Cause.PROVIDER, "en")).startsWith("The tutor had a problem");
    assertThat(TutorUnavailability.studentMessage(Cause.TIMEOUT, "pt")).startsWith("O tutor demorou demais");
    assertThat(TutorUnavailability.studentMessage(Cause.CAPACITY, "PT")).startsWith("O limite de uso");
    assertThat(TutorUnavailability.studentMessage(Cause.PROVIDER, "pt")).startsWith("O tutor teve um problema");
  }

  @ParameterizedTest
  @EnumSource(Signal.class)
  void everyGatewaySignalIsDescribed(Signal signal) {
    assertThat(TutorUnavailability.describe(signal, ProviderFailureCategory.UNKNOWN)).isNotBlank();
  }

  @ParameterizedTest
  @EnumSource(ProviderFailureCategory.class)
  void everyProviderCategoryIsDescribed(ProviderFailureCategory category) {
    assertThat(TutorUnavailability.describe(Signal.PROVIDER, category)).isNotBlank();
  }

  @Test
  void describesTheCasesSeenInProduction() {
    assertThat(TutorUnavailability.describe(Signal.DEADLINE_EXHAUSTED, null))
        .isEqualTo("se terminó el plazo del turno");
    assertThat(TutorUnavailability.describe(Signal.BREAKER_REJECTED, null)).startsWith("salteado");
    assertThat(TutorUnavailability.describe(Signal.PROVIDER, ProviderFailureCategory.CAPACITY_LIMITED))
        .contains("limitó el uso");
    assertThat(TutorUnavailability.describe(Signal.PROVIDER, null)).isEqualTo("falla del proveedor sin detalle");
  }
}
