package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingReasonScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Detail;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.FallbackCap;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** C7: el respaldo con tope reserva antes de salir, ajusta al costo real, devuelve lo reservado si la llamada no
 * generó y cobra lo reservado ante un timeout o un resultado incierto. */
class FunctionPolicyContextTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final BigDecimal CAP = new BigDecimal("5.00");
  private static final FallbackSpendPort.Key KEY =
      new FallbackSpendPort.Key(UUID.randomUUID(), UUID.randomUUID(), ModelFunction.TUTOR, "2026-11");

  private final FallbackSpendPort spend = mock(FallbackSpendPort.class);
  private final FunctionPolicyContext context = new FunctionPolicyContext(mock(FunctionPolicyPort.class),
      mock(PersonalKeyOrganization.class), spend, mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));

  private static Decision serving(Source primary, RoutingReason reason, boolean capped) {
    var cap = capped ? new FallbackCap(KEY, CAP, Instant.parse("2026-12-01T00:00:00Z")) : null;
    return Decision.of(Status.AVAILABLE, primary, Source.NONE, null, new Outcome(FunctionMode.ORGANIZATION,
        Optional.empty(), null, new FunctionAvailabilityResolver.Chosen(Optional.empty(), Optional.empty(),
            Optional.empty()), new Detail(null, reason, false, cap)));
  }

  @Test
  void aCappedFallbackReservesThenSettlesWithTheRealCost() {
    when(spend.reserve(eq(KEY), eq(CAP), any())).thenReturn(true);
    var reason = new AtomicReference<RoutingReason>();

    var result = context.underOrganization(serving(Source.ORGANIZATION, RoutingReason.ORG_FALLBACK, true), null,
        () -> {
          reason.set(RoutingReasonScope.current().orElse(null));
          return "ok";
        }, answer -> new BigDecimal("0.40"));

    assertThat(result).isEqualTo("ok");
    assertThat(reason.get()).isEqualTo(RoutingReason.ORG_FALLBACK);
    verify(spend).settle(eq(KEY), any(), eq(new BigDecimal("0.40")));
    verify(spend, never()).release(any(), any());
  }

  @Test
  void aReservationThatDoesNotFitNeverCallsTheOrganization() {
    when(spend.reserve(any(), any(), any())).thenReturn(false);

    assertThatThrownBy(() -> context.underOrganization(serving(Source.ORGANIZATION, RoutingReason.ORG_FALLBACK, true),
        null, () -> {
          throw new AssertionError("no debe salir al proveedor");
        }, answer -> BigDecimal.ZERO)).isInstanceOf(CodedException.class)
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_FALLBACK_CAP_REACHED);
  }

  @Test
  void aCallThatDidNotGenerateReleasesTheReservation() {
    when(spend.reserve(any(), any(), any())).thenReturn(true);

    assertThatThrownBy(() -> context.underOrganization(serving(Source.ORGANIZATION, RoutingReason.ORG_FALLBACK, true),
        null, () -> {
          throw new IllegalStateException("falló");
        }, answer -> BigDecimal.ZERO)).isInstanceOf(IllegalStateException.class);

    verify(spend).release(eq(KEY), any());
    verify(spend, never()).settle(any(), any(), any());
  }

  @Test
  void aTimeoutOrAnUncertainResultChargesWhatWasReserved() {
    when(spend.reserve(any(), any(), any())).thenReturn(true);
    var decision = serving(Source.ORGANIZATION, RoutingReason.ORG_FALLBACK, true);

    assertThatThrownBy(() -> context.underOrganization(decision, null, () -> {
      throw new ModelTimeoutException("timeout");
    }, answer -> BigDecimal.ZERO)).isInstanceOf(ModelTimeoutException.class);
    assertThatThrownBy(() -> context.underOrganization(decision, null, () -> {
      throw new InferenceOutcomeUnknownException("incierto", null);
    }, answer -> BigDecimal.ZERO)).isInstanceOf(InferenceOutcomeUnknownException.class);
    assertThatThrownBy(() -> context.underOrganization(decision, null, () -> {
      throw new InvalidModelResponseException("respuesta inválida");
    }, answer -> BigDecimal.ZERO)).isInstanceOf(InvalidModelResponseException.class);

    verify(spend, org.mockito.Mockito.times(3)).settle(eq(KEY), eq(BigDecimal.ZERO), eq(BigDecimal.ZERO));
    verify(spend, never()).release(any(), any());
  }

  @Test
  void theNormalOrganizationPathAndAnUncappedFallbackNeverTouchTheLedger() {
    var normal = context.underOrganization(serving(Source.ORGANIZATION, RoutingReason.ORG, false), null,
        () -> RoutingReasonScope.current().orElse(null), answer -> BigDecimal.ZERO);
    var uncapped = context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, false), null,
        () -> RoutingReasonScope.current().orElse(null), answer -> BigDecimal.ZERO);

    assertThat(normal).isEqualTo(RoutingReason.ORG);
    assertThat(uncapped).as("tras fallar la key del docente es respaldo").isEqualTo(RoutingReason.ORG_FALLBACK);
    verifyNoInteractions(spend);
  }

  @Test
  void periodKeysFollowTheCalendarAndTheCapReopensAtTheEndOfThePeriod() {
    assertThat(FunctionPolicyContext.periodKey(FallbackCapPeriod.MONTH, NOW)).isEqualTo("2026-11");
    assertThat(FunctionPolicyContext.periodKey(FallbackCapPeriod.WEEK, NOW)).isEqualTo("2026-W46");
    assertThat(FunctionPolicyContext.periodKey(FallbackCapPeriod.COURSE, NOW)).isEqualTo("COURSE");
    assertThat(FunctionPolicyContext.periodKey(null, NOW)).isEqualTo("COURSE");
    assertThat(context.periodEnd(FallbackCapPeriod.MONTH)).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
    assertThat(context.periodEnd(FallbackCapPeriod.WEEK)).isEqualTo(Instant.parse("2026-11-16T00:00:00Z"));
    assertThat(context.periodEnd(FallbackCapPeriod.COURSE)).isNull();
  }

  @Test
  void aCourseWithoutOrganizationGetsTheDefaultPolicyAndAFunctionWithoutRowToo() {
    var policies = mock(FunctionPolicyPort.class);
    var withPolicies = new FunctionPolicyContext(policies, mock(PersonalKeyOrganization.class), spend,
        mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));
    var org = UUID.randomUUID();

    assertThat(withPolicies.policy(null, ModelFunction.TUTOR))
        .isEqualTo(FunctionAvailabilityPolicy.defaultFor(ModelFunction.TUTOR));
    assertThat(withPolicies.policy(org, ModelFunction.GENERATOR).fallbackToOrganization()).isFalse();
    assertThat(withPolicies.policy(org, ModelFunction.TUTOR).mode()).isEqualTo(FunctionMode.ORGANIZATION);
  }

  @Test
  void anActiveCourseExceptionOverridesOrganizationPolicyAndNullCourseUsesOrganization() {
    var policies = mock(FunctionPolicyPort.class);
    var org = UUID.randomUUID();
    var course = UUID.randomUUID();
    var organizationPolicy = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
    var coursePolicy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF,
        false, null, null, 48, null, 1, null, NOW);
    when(policies.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(organizationPolicy));
    when(policies.findCourseAt(org, course, ModelFunction.TUTOR, NOW)).thenReturn(Optional.of(coursePolicy));
    var withPolicies = new FunctionPolicyContext(policies, mock(PersonalKeyOrganization.class), spend,
        mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));

    assertThat(withPolicies.policy(org, course, ModelFunction.TUTOR)).isEqualTo(coursePolicy);
    assertThat(withPolicies.policy(org, (UUID) null, ModelFunction.TUTOR)).isEqualTo(organizationPolicy);
    assertThat(withPolicies.policy(org, UUID.randomUUID(), ModelFunction.TUTOR)).isEqualTo(organizationPolicy);
  }

  @Test
  void policyResolverFollowsTheCourseAndOrganizationTruthTable() {
    record Case(String label, boolean organizationRow, boolean courseRow, boolean courseContext,
        FunctionMode expectedMode) { }
    var cases = java.util.List.of(
        new Case("no rows uses the organization default", false, false, true, FunctionMode.ORGANIZATION),
        new Case("organization row applies without a course override", true, false, true, FunctionMode.OFF),
        new Case("active course row overrides organization", true, true, true, FunctionMode.TEACHER_KEY_ONLY),
        new Case("null course uses the organization row", true, true, false, FunctionMode.OFF),
        new Case("another course without a row uses organization", true, true, true, FunctionMode.OFF));

    for (Case scenario : cases) {
      var policies = mock(FunctionPolicyPort.class);
      var org = UUID.randomUUID();
      var course = UUID.randomUUID();
      var otherCourse = UUID.randomUUID();
      var organizationPolicy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF,
          true, null, null, 72, null, 1, null, NOW);
      var coursePolicy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY,
          false, null, null, 48, null, 1, null, NOW);
      when(policies.find(org, ModelFunction.TUTOR)).thenReturn(scenario.organizationRow()
          ? Optional.of(organizationPolicy) : Optional.empty());
      when(policies.findCourseAt(org, course, ModelFunction.TUTOR, NOW)).thenReturn(scenario.courseRow()
          ? Optional.of(coursePolicy) : Optional.empty());
      var context = new FunctionPolicyContext(policies, mock(PersonalKeyOrganization.class), spend,
          mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));
      UUID requestedCourse = scenario.courseContext() ? course : null;
      if (scenario.label().startsWith("another course")) {
        requestedCourse = otherCourse;
      }

      assertThat(context.policy(org, requestedCourse, ModelFunction.TUTOR)).as(scenario.label())
          .extracting(FunctionAvailabilityPolicy::mode).isEqualTo(scenario.expectedMode());
    }
  }
}
