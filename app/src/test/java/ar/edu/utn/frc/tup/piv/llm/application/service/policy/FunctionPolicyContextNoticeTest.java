package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Detail;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.FallbackCap;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Adenda §6.5 y §6.6: salir por la organización como respaldo avisa al dueño de la activación; llegar al tope
 * también. La salida normal por la organización no avisa, y un aviso que falla no cambia la respuesta. */
class FunctionPolicyContextNoticeTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final FallbackSpendPort.Key KEY =
      new FallbackSpendPort.Key(UUID.randomUUID(), UUID.randomUUID(), ModelFunction.TUTOR, "2026-11");

  private final FallbackSpendPort spend = mock(FallbackSpendPort.class);
  private final TeacherNoticePort notices = mock(TeacherNoticePort.class);
  private final FunctionPolicyContext context = new FunctionPolicyContext(mock(FunctionPolicyPort.class),
      mock(PersonalKeyOrganization.class), spend, mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));

  FunctionPolicyContextNoticeTest() {
    context.setNotices(notices);
  }

  private static Decision serving(Source primary, RoutingReason reason, FallbackCap cap) {
    return Decision.of(Status.AVAILABLE, primary, Source.NONE, null, new Outcome(FunctionMode.ORGANIZATION,
        Optional.empty(), null, new FunctionAvailabilityResolver.Chosen(Optional.empty(), Optional.empty(),
            Optional.empty()), new Detail(null, reason, false, cap)));
  }

  private static FallbackCap capped() {
    return new FallbackCap(KEY, new BigDecimal("5.00"), null);
  }

  @Test
  void aFallbackWithCapNotifiesAfterTheCallGenerated() {
    when(spend.reserve(any(), any(), any())).thenReturn(true);

    context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, capped()), null, () -> "ok",
        answer -> BigDecimal.ONE);

    verify(notices).fallbackUsed(KEY);
  }

  @Test
  void aFallbackWithoutCapAmountStillNotifiesBecauseTheCapCarriesTheCourseAndFunction() {
    var uncapped = new FallbackCap(KEY, null, null);

    context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, uncapped), null, () -> "ok",
        answer -> BigDecimal.ZERO);

    verify(notices).fallbackUsed(KEY);
    verifyNoInteractions(spend);
  }

  @Test
  void aFallbackThatFailsDoesNotNotifyUse() {
    when(spend.reserve(any(), any(), any())).thenReturn(true);

    assertThatThrownBy(() -> context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, capped()),
        null, () -> {
          throw new IllegalStateException("el proveedor falló");
        }, answer -> BigDecimal.ONE)).isInstanceOf(IllegalStateException.class);

    verify(notices, never()).fallbackUsed(any());
  }

  @Test
  void theNormalOrganizationRouteIsNotAFallbackAndNotifiesNobody() {
    context.underOrganization(serving(Source.ORGANIZATION, RoutingReason.ORG, null), null, () -> "ok",
        answer -> BigDecimal.ZERO);

    verifyNoInteractions(notices);
  }

  @Test
  void aReservationThatDoesNotFitNotifiesTheCapWasReached() {
    when(spend.reserve(any(), any(), any())).thenReturn(false);

    assertThatThrownBy(() -> context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, capped()),
        null, () -> "ok", answer -> BigDecimal.ONE)).isNotNull();

    verify(notices).fallbackCapReached(KEY, new BigDecimal("5.00"));
    verify(notices, never()).fallbackUsed(any());
  }

  @Test
  void aDecisionCutByTheCapNotifiesItAndOtherCutsDoNot() {
    var byCap = Decision.of(Status.UNAVAILABLE, Source.NONE, Source.NONE, Reason.FALLBACK_CAP, new Outcome(
        FunctionMode.ORGANIZATION, Optional.empty(), null, new FunctionAvailabilityResolver.Chosen(Optional.empty(),
            Optional.empty(), Optional.empty()), new Detail(null, null, true, capped())));
    var byKey = Decision.of(Status.UNAVAILABLE, Source.NONE, Source.NONE, Reason.KEY_SUSPENDED, new Outcome(
        FunctionMode.ORGANIZATION, Optional.empty(), null, new FunctionAvailabilityResolver.Chosen(Optional.empty(),
            Optional.empty(), Optional.empty()), new Detail(null, null, true, capped())));

    context.announceCapReached(byKey);
    verifyNoInteractions(notices);
    context.announceCapReached(byCap);

    verify(notices).fallbackCapReached(KEY, new BigDecimal("5.00"));
  }

  @Test
  void aNoticeThatFailsDoesNotChangeTheAnswerAlreadyGenerated() {
    when(spend.reserve(any(), any(), any())).thenReturn(true);
    doThrow(new IllegalStateException("outbox caído")).when(notices).fallbackUsed(any());

    var answer = context.underOrganization(serving(Source.PERSONAL, RoutingReason.PERSONAL, capped()), null,
        () -> "ok", result -> BigDecimal.ONE);

    assertThat(answer).isEqualTo("ok");
  }
}
