package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Validación e identidad; las reglas económicas y la auditoría se prueban en ProviderCostExposureResolutionIT. */
class ExposureResolutionServiceTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OPERATION = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private final ExposureResolutionPort ledger = mock(ExposureResolutionPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final ExposureResolutionService service = new ExposureResolutionService(ledger, organizations);
  private final CallerIdentity admin = CallerIdentity.ofUser(ADMIN, "admin-request", "00-trace");

  @Test
  void buildsTheCommandFromTheHumanAdministratorAndItsOrganization() {
    UUID key = UUID.randomUUID();
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    when(ledger.resolveExposure(any())).thenReturn(resolution());
    var result = service.resolve(input(1L, "  Timeout del clasificador  ", "  TICKET-1  ", key), admin);
    var command = ArgumentCaptor.forClass(ExposureResolutionPort.Command.class);
    verify(ledger).resolveExposure(command.capture());
    assertThat(command.getValue()).isEqualTo(new ExposureResolutionPort.Command(ORGANIZATION, COURSE, OPERATION, 1L,
        new ExposureResolutionPort.Decision("Timeout del clasificador", "TICKET-1", key),
        new ExposureResolutionPort.Actor(ADMIN, "admin-request", "00-trace")));
    assertThat(result.releasedUsd()).isEqualByComparingTo("0.009984");
  }

  @Test
  void withoutAnAssertedOrganizationTheOperationDoesNotExist() {
    when(organizations.organizationId()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.MISSING_CONFIGURATION));
    verifyNoInteractions(ledger);
  }

  @Test
  void rejectsServicesAnonymousCallersAndInvalidInputBeforeTouchingTheLedger() {
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    // Un servicio con un ADMIN delegado tampoco decide pérdidas institucionales.
    var delegatingService = new CallerIdentity("backoffice-service", UUID.randomUUID(), "req", "trace");
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), delegatingService))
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
    assertThatThrownBy(() -> new ExposureResolutionService.Input(null, OPERATION, 1L, "m", "r", UUID.randomUUID()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ExposureResolutionPort.Command(ORGANIZATION, COURSE, OPERATION, 0L,
        new ExposureResolutionPort.Decision("m", "r", UUID.randomUUID()),
        new ExposureResolutionPort.Actor(ADMIN, "req", "trace"))).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(ledger);
  }

  @Test
  void ledgerRejectionsPropagateUnchanged() {
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    when(ledger.resolveExposure(any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE));
    assertThatThrownBy(() -> service.resolve(input(1L, "motivo", "ref", UUID.randomUUID()), admin))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.INVALID_EVIDENCE));
  }

  @Test
  void listsOnlyForAHumanAdministratorOfTheAssertedOrganizationWithABoundedPage() {
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    var page = new ExposureResolutionPort.Exposures(0, java.util.List.of());
    when(ledger.pendingExposures(new ExposureResolutionPort.Query(ORGANIZATION, COURSE, 50))).thenReturn(page);
    assertThat(service.pendingExposures(COURSE, 50, admin)).isSameAs(page);
    var delegatingService = new CallerIdentity("backoffice-service", UUID.randomUUID(), "req", "trace");
    for (int invalid : new int[] {0, -1, ExposureResolutionService.MAX_PAGE + 1}) {
      assertThatThrownBy(() -> service.pendingExposures(COURSE, invalid, admin))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
    assertThatThrownBy(() -> service.pendingExposures(COURSE, 10, delegatingService))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.pendingExposures(COURSE, 10, null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> new ExposureResolutionPort.Query(ORGANIZATION, COURSE, 0))
        .isInstanceOf(IllegalArgumentException.class);
    when(organizations.organizationId()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.pendingExposures(COURSE, 10, admin))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.MISSING_CONFIGURATION));
    verify(ledger).pendingExposures(any());
  }

  @Test
  void anExposureIsResolvableOnlyWithoutBlocker() {
    var origin = new ExposureResolutionPort.Origin(null, "MODERATOR", "req");
    var retention = new ExposureResolutionPort.Retention(BigDecimal.ONE, 1);
    var timeline = new ExposureResolutionPort.Timeline(Instant.EPOCH, Instant.EPOCH);
    assertThat(new ExposureResolutionPort.Exposure(OPERATION, 1, origin, retention, timeline, null).resolvable()).isTrue();
    assertThat(new ExposureResolutionPort.Exposure(OPERATION, 1, origin, retention, timeline,
        ExposureResolutionPort.Blocker.IN_FLIGHT).resolvable()).isFalse();
  }

  private static ExposureResolutionService.Input input(Long generation, String reason, String evidence, UUID key) {
    return new ExposureResolutionService.Input(COURSE, OPERATION, generation, reason, evidence, key);
  }

  private static ExposureResolutionPort.Resolution resolution() {
    return new ExposureResolutionPort.Resolution(UUID.randomUUID(), OPERATION,
        ExposureResolutionPort.INSTITUTIONAL_LOSS, new BigDecimal("0.00998400"),
        new ExposureResolutionPort.Authorship(ADMIN, "motivo", "ref", Instant.EPOCH), false);
  }
}
