package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@DisplayName("M2 · política de disponibilidad: default, validaciones, vigencia")
class FunctionAvailabilityPolicyTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ADMIN = UUID.fromString("b0000000-0000-4000-8000-00000000000b");

  private static FunctionAvailabilityPolicy policy(FunctionMode mode, PendingModeChange pending) {
    return new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, mode, true, null, null, 72, pending, 1, ADMIN, NOW);
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, mode = EnumSource.Mode.EXCLUDE,
      names = {"SOCIAL_MODERATION", "SOCIAL_MODERATION_QUEUE", "SOCIAL_MODERATION_BATCH", "GENERATOR"})
  void theDefaultIsOrganizationWithFallbackForEveryFunctionButGenerator(ModelFunction function) {
    var policy = FunctionAvailabilityPolicy.defaultFor(function);

    assertThat(policy.mode()).as("modo").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(policy.fallbackToOrganization()).as("respaldo").isTrue();
    assertThat(policy.fallbackCapUsd()).as("sin tope").isNull();
    assertThat(policy.aiHoldHours()).as("retención").isEqualTo(FunctionAvailabilityPolicy.DEFAULT_AI_HOLD_HOURS);
    assertThat(policy.version()).as("sin guardar").isZero();
    assertThat(policy.pending()).as("sin cambio programado").isNull();
  }

  @Test
  void generatorDefaultsWithoutFallbackAndAgentHasItsOwnMode() {
    var generator = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.GENERATOR);
    var agent = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.AGENT);

    assertThat(generator.fallbackToOrganization()).as("GENERATOR no cae a la organización").isFalse();
    assertThat(generator.mode()).as("GENERATOR modo").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(generator.organizationId()).as("organización").isEqualTo(ORG);
    assertThat(agent.mode()).as("AGENT ya no hereda: modo propio").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(agent.effectiveAt(NOW)).as("AGENT con modo efectivo propio").contains(FunctionMode.ORGANIZATION);
    assertThat(agent.fallbackToOrganization()).as("AGENT con respaldo, como las demás").isTrue();
  }

  @Test
  void socialModerationNeverHasAPolicy() {
    for (ModelFunction function : Arrays.stream(ModelFunction.values())
        .filter(f -> f.name().startsWith("SOCIAL_MODERATION")).toList()) {
      assertThatThrownBy(() -> FunctionAvailabilityPolicy.defaultFor(ORG, function))
          .as(function.name()).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void agentAcceptsAnOwnModeAndPendingChangeAndEveryFunctionRequiresAMode() {
    var pending = new PendingModeChange(FunctionMode.OFF, NOW, ADMIN, NOW);

    var agent = new FunctionAvailabilityPolicy(
        ORG, ModelFunction.AGENT, FunctionMode.TEACHER_KEY_ONLY, true, null, null, 72, pending, 1, ADMIN, NOW);
    assertThat(agent.mode()).as("AGENT con modo").isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(agent.effectiveAt(NOW)).as("AGENT con pendiente vencido").contains(FunctionMode.OFF);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(
        ORG, ModelFunction.AGENT, null, true, null, null, 72, null, 1, ADMIN, NOW))
        .as("AGENT sin modo").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> policy(null, null)).as("TUTOR sin modo").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aCapNeedsFallbackAPositiveAmountAndAPeriodAndAPeriodNeedsACap() {
    var cap = new BigDecimal("5.00");

    assertThat(new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, true, cap,
        FallbackCapPeriod.MONTH, 72, null, 1, ADMIN, NOW).fallbackCapUsd()).as("tope válido").isEqualTo(cap);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, false, cap,
        FallbackCapPeriod.MONTH, 72, null, 1, ADMIN, NOW)).as("tope sin respaldo")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, true,
        BigDecimal.ZERO, FallbackCapPeriod.MONTH, 72, null, 1, ADMIN, NOW)).as("tope cero")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, true, cap,
        null, 72, null, 1, ADMIN, NOW)).as("tope sin período").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, true, null,
        FallbackCapPeriod.WEEK, 72, null, 1, ADMIN, NOW)).as("período sin tope")
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void holdHoursMustBePositiveAndVersionNonNegative() {
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, true, null,
        null, 0, null, 1, ADMIN, NOW)).as("retención 0").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.OFF, true, null,
        null, 72, null, -1, ADMIN, NOW)).as("versión negativa").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aPendingChangeToOrganizationIsRejectedBecauseThatChangeIsImmediate() {
    assertThatThrownBy(() -> new PendingModeChange(FunctionMode.ORGANIZATION, NOW, ADMIN, NOW))
        .as("pendiente a ORGANIZATION").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theChangeToOrganizationIsImmediateEvenWithADate() {
    assertThat(FunctionAvailabilityPolicy.schedule(NOW, FunctionMode.ORGANIZATION, null)).as("sin fecha").isEqualTo(NOW);
    assertThat(FunctionAvailabilityPolicy.schedule(NOW, FunctionMode.ORGANIZATION, NOW.plusSeconds(86_400)))
        .as("la fecha se ignora").isEqualTo(NOW);
  }

  @ParameterizedTest
  @EnumSource(value = FunctionMode.class, names = {"TEACHER_KEY_ONLY", "OFF"})
  void teacherKeyOnlyAndOffDefaultToSevenDaysOrKeepTheGivenDate(FunctionMode mode) {
    Instant given = NOW.plusSeconds(3_600);

    assertThat(FunctionAvailabilityPolicy.schedule(NOW, mode, null)).as("omitida: +7 días")
        .isEqualTo(Instant.parse("2026-11-17T12:00:00Z"));
    assertThat(FunctionAvailabilityPolicy.schedule(NOW, mode, given)).as("la dada").isEqualTo(given);
    assertThat(FunctionAvailabilityPolicy.schedule(NOW, mode, NOW.minusSeconds(60))).as("una pasada rige ya")
        .isEqualTo(NOW);
  }

  @Test
  void anExpiredPendingChangeAlreadyGovernsWithoutWaitingForAWorker() {
    var pending = new PendingModeChange(FunctionMode.OFF, NOW, ADMIN, NOW.minusSeconds(3_600));
    var policy = policy(FunctionMode.ORGANIZATION, pending);

    assertThat(policy.effectiveAt(NOW.minusSeconds(1))).as("antes de la fecha")
        .isEqualTo(Optional.of(FunctionMode.ORGANIZATION));
    assertThat(policy.effectiveAt(NOW)).as("en la fecha").isEqualTo(Optional.of(FunctionMode.OFF));
    assertThat(policy.effectiveAt(NOW.plusSeconds(1))).as("después de la fecha")
        .isEqualTo(Optional.of(FunctionMode.OFF));
    assertThat(policy(FunctionMode.TEACHER_KEY_ONLY, null).effectiveAt(NOW)).as("sin pendiente")
        .isEqualTo(Optional.of(FunctionMode.TEACHER_KEY_ONLY));
  }

  @Test
  void aDuePendingChangeBringsItsFallbackAndCapWithTheMode() {
    var fallback = new PendingFallback(true, new BigDecimal("5"), FallbackCapPeriod.WEEK);
    var pending = new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, NOW, ADMIN, NOW.minusSeconds(60), fallback);
    var policy = new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.ORGANIZATION, false, null,
        null, 72, pending, 3, ADMIN, NOW);

    assertThat(policy.inForceAt(NOW.minusSeconds(1))).as("antes de la fecha rige lo de hoy").isSameAs(policy);
    var inForce = policy.inForceAt(NOW);
    assertThat(inForce.mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(inForce.fallbackToOrganization()).isTrue();
    assertThat(inForce.fallbackCapUsd()).isEqualByComparingTo("5");
    assertThat(inForce.fallbackCapPeriod()).isEqualTo(FallbackCapPeriod.WEEK);
    assertThat(inForce.pending()).as("ya aplicado").isNull();
    assertThat(inForce.version()).as("misma fila").isEqualTo(3);
  }

  @Test
  void aDuePendingChangeWithoutFallbackKeepsTheOneInForce() {
    var pending = new PendingModeChange(FunctionMode.OFF, NOW, ADMIN, NOW.minusSeconds(60));
    var policy = new FunctionAvailabilityPolicy(ORG, ModelFunction.TUTOR, FunctionMode.ORGANIZATION, true,
        new BigDecimal("8"), FallbackCapPeriod.MONTH, 72, pending, 1, ADMIN, NOW);

    var inForce = policy.inForceAt(NOW);

    assertThat(inForce.mode()).isEqualTo(FunctionMode.OFF);
    assertThat(inForce.fallbackToOrganization()).isTrue();
    assertThat(inForce.fallbackCapUsd()).isEqualByComparingTo("8");
    assertThat(inForce.fallbackCapPeriod()).isEqualTo(FallbackCapPeriod.MONTH);
    var withoutPending = policy(FunctionMode.OFF, null);
    assertThat(withoutPending.inForceAt(NOW)).as("sin pendiente").isSameAs(withoutPending);
  }

  @Test
  void aScheduledFallbackFollowsTheSameCapRulesAsTheOneInForce() {
    var cap = new BigDecimal("3");
    assertThatThrownBy(() -> new PendingFallback(false, cap, FallbackCapPeriod.MONTH)).as("tope sin respaldo")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PendingFallback(true, BigDecimal.ZERO, FallbackCapPeriod.MONTH)).as("tope cero")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PendingFallback(true, cap, null)).as("tope sin período")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PendingFallback(true, null, FallbackCapPeriod.MONTH)).as("período sin tope")
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new PendingFallback(false, null, null).toOrganization()).as("sin respaldo").isFalse();
    assertThat(new PendingModeChange(FunctionMode.OFF, NOW, ADMIN, NOW).fallback()).as("mantiene el vigente")
        .isNull();
  }

  @Test
  void historyEntriesNeedAReasonAndNeverBelongToSocialModeration() {
    assertThatThrownBy(() -> entry(ModelFunction.TUTOR, " ")).as("sin motivo")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> entry(ModelFunction.TUTOR, "x".repeat(501))).as("motivo largo")
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> entry(ModelFunction.SOCIAL_MODERATION, "motivo")).as("moderación social")
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(entry(ModelFunction.TUTOR, "motivo").action()).as("válida").isEqualTo(PolicyHistoryAction.CHANGED);
  }

  private static FunctionPolicyHistoryEntry entry(ModelFunction function, String reason) {
    return new FunctionPolicyHistoryEntry(ORG, function, PolicyHistoryAction.CHANGED, null, FunctionMode.OFF, true,
        null, null, 72, NOW, ADMIN, reason, null, null);
  }
}
