package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Adenda §6.7 a §6.9 desde el admin: programar avisa del cambio programado; aplicar ya avisa del cambio (o de
 * la vuelta a ORGANIZATION, que además despierta lo retenido); habilitar el respaldo también despierta. */
class FunctionPolicyAdminServiceNoticeTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final TeacherNoticePort notices = mock(TeacherNoticePort.class);
  private final AiHoldWakeup wakeup = mock(AiHoldWakeup.class);
  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final FunctionPolicyAdminService service = new FunctionPolicyAdminService(policies,
      mock(FunctionPolicyHistoryPort.class), mock(FunctionPolicyImpactPort.class), Clock.fixed(NOW, ZoneOffset.UTC),
      new FunctionPolicyAvailabilityPorts(configs, chains,
          new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()));

  FunctionPolicyAdminServiceNoticeTest() {
    service.setNotices(notices);
    service.setWakeup(wakeup);
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(configs.findConfiguration(ModelFunction.GENERATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    when(policies.save(any())).thenAnswer(call -> call.getArgument(0));
    when(policies.schedulePending(any(), any(), any(), anyInt())).thenAnswer(call -> {
      FunctionAvailabilityPolicy base = FunctionAvailabilityPolicy.defaultFor(ORG, call.getArgument(1));
      return new FunctionAvailabilityPolicy(ORG, base.function(), base.mode(), base.fallbackToOrganization(),
          null, null, base.aiHoldHours(), call.getArgument(2), 2, ADMIN, NOW);
    });
  }

  private static Change change(FunctionMode mode, Instant at, boolean fallback) {
    return new Change(mode, at, fallback, null, null, null, false, "motivo");
  }

  @Test
  void aScheduledChangeNotifiesTheOwnersAndTheAdminWithTheEffectiveDate() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null, false), ADMIN, null);

    verify(notices).modeChangeScheduled(ORG, ModelFunction.TUTOR, FunctionMode.OFF,
        NOW.plus(Duration.ofDays(7)), ADMIN);
    verify(notices, never()).modeChanged(any(), any(), any(), any(), anyInt());
    verifyNoInteractions(wakeup);
  }

  @Test
  void anImmediateChangeToAnotherModeNotifiesTheChangeNotTheReturn() {
    service.change(ORG, ModelFunction.EVALUATOR, change(FunctionMode.OFF, NOW.minus(Duration.ofDays(1)), false),
        ADMIN, null);

    verify(notices).modeChanged(ORG, ModelFunction.EVALUATOR, FunctionMode.OFF, ADMIN, 0);
    verify(notices, never()).returnedToOrganization(any(), any(), anyInt());
    verify(notices, never()).modeChangeScheduled(any(), any(), any(), any(), any());
    verifyNoInteractions(wakeup);
  }

  @Test
  void returningToOrganizationNotifiesTheKeyOwnersAndWakesWhatWasHeld() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null, false), ADMIN, null);

    verify(notices).returnedToOrganization(ORG, ModelFunction.TUTOR, 0);
    verify(notices, never()).modeChanged(any(), any(), any(), any(), anyInt());
    verify(wakeup).review();
  }

  @Test
  void aScheduledFallbackDoesNotWakeWhatWasHeldBeforeItsDate() {
    // El generador parte sin respaldo: el programado rige recién en su fecha,
    // y es el worker el que despierta lo retenido al aplicarlo.
    service.change(ORG, ModelFunction.GENERATOR, change(FunctionMode.TEACHER_KEY_ONLY, null, true), ADMIN, null);

    verify(wakeup, never()).review();
  }

  @Test
  void aChangeWithoutAModeIsRejectedAndNotifiesNobody() {
    // El agente tiene modo propio desde V276: sin modo el pedido ya no se guarda.
    assertThatThrownBy(() -> service.change(ORG, ModelFunction.AGENT, change(null, null, false), ADMIN, null))
        .isInstanceOf(CodedException.class);

    verifyNoInteractions(notices);
  }
}
