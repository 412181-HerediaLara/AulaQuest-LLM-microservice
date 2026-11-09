package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Validación, identidad y auditoría; las reglas económicas se prueban en ProviderCostExposureResolutionIT. */
class ExposureResolutionServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OPERATION = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private final ExposureResolutionPort ledger = mock(ExposureResolutionPort.class);
  private final AuditLoggingPort audit = mock(AuditLoggingPort.class);
  private final ExposureResolutionService service = new ExposureResolutionService(ledger, audit);
  private final CallerIdentity admin = CallerIdentity.ofUser(ADMIN, "admin-request", "00-trace");

  @Test
  void buildsTheCommandFromTheHumanAdministratorAndAuditsTheDecision() {
    UUID key = UUID.randomUUID();
    when(ledger.resolveExposure(any())).thenReturn(resolution(false));
    var result = service.resolve(input(1L, "  Timeout del clasificador  ", "  TICKET-1  ", key), admin);
    var command = ArgumentCaptor.forClass(ExposureResolutionPort.Command.class);
    verify(ledger).resolveExposure(command.capture());
    assertThat(command.getValue()).isEqualTo(new ExposureResolutionPort.Command(COURSE, OPERATION, 1L,
        "Timeout del clasificador", "TICKET-1", key, ADMIN, "admin-request", "00-trace"));
    var details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq(ExposureResolutionService.AUDIT_ACTION), eq("gateway-economic-operation"), eq(OPERATION),
        eq(admin), details.capture());
    assertThat(details.getValue()).contains("\"decision\":\"INSTITUTIONAL_LOSS\"", "\"released_usd\":\"0.00998400\"",
        "\"replay\":false").doesNotContain("Timeout");
    assertThat(result.releasedUsd()).isEqualByComparingTo("0.009984");
  }

  @Test
  void aReplayIsAuditedAsSuch() {
    when(ledger.resolveExposure(any())).thenReturn(resolution(true));
    assertThat(service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), admin).replay()).isTrue();
    verify(audit).record(anyString(), anyString(), eq(OPERATION), eq(admin), org.mockito.ArgumentMatchers.contains("\"replay\":true"));
  }

  @Test
  void rejectsServicesAnonymousCallersAndInvalidInputBeforeTouchingTheLedger() {
    // Un servicio con un ADMIN delegado tampoco decide pérdidas institucionales.
    var service2 = new CallerIdentity("backoffice-service", UUID.randomUUID(), "req", "trace");
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), service2))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(null, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(0L, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "  ", "ref", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", " ", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "x".repeat(201), UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref\nforjada", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.resolve(input(1L, "m".repeat(501), "ref", UUID.randomUUID()), admin))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    verifyNoInteractions(ledger, audit);
  }

  @Test
  void ledgerRejectionsPropagateWithoutAuditingADecisionThatDidNotHappen() {
    when(ledger.resolveExposure(any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.OPERATION_CLOSED));
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.OPERATION_CLOSED));
    verifyNoInteractions(audit);
  }

  @Test
  void anAuditFailureIsReportedAsUnavailableSoTheReplayAuditsAgain() {
    when(ledger.resolveExposure(any())).thenReturn(resolution(false));
    doThrow(new IllegalStateException("audit down")).when(audit).record(any(), any(), any(), any(), any());
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE));
  }

  private static ExposureResolutionService.Input input(Long generation, String reason, String evidence, UUID key) {
    return new ExposureResolutionService.Input(COURSE, OPERATION, generation, reason, evidence, key);
  }

  private static ExposureResolutionPort.Resolution resolution(boolean replay) {
    return new ExposureResolutionPort.Resolution(UUID.randomUUID(), OPERATION, UUID.randomUUID(),
        ExposureResolutionPort.INSTITUTIONAL_LOSS, new BigDecimal("0.00998400"), ADMIN, "motivo", "ref",
        Instant.EPOCH, replay);
  }
}
