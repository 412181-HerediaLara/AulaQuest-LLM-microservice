package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Al suspenderse una key personal el dueño recibe el aviso que corresponde a su motivo (adenda §6.1 y §6.2);
 * una key de la plataforma no avisa a nadie y un aviso que falla no cambia el error de la llamada. */
class CredentialEconomicAvailabilityNoticeTest {
  private final UUID id = UUID.randomUUID();
  private final CredentialEconomicAvailabilityPort store = mock(CredentialEconomicAvailabilityPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final TeacherNoticePort notices = mock(TeacherNoticePort.class);
  private final CredentialEconomicAvailability availability = new CredentialEconomicAvailability(false, store,
      credentials, 2, 5, 20);
  private final ProviderCredentialPort.Credential personal = credential(UUID.randomUUID());

  @BeforeEach
  void arrange() {
    availability.setNotices(notices);
    when(credentials.get(id)).thenReturn(Optional.of(personal));
    when(store.suspension(any())).thenReturn(Optional.empty());
  }

  @Test
  void aKeyThatRunsOutOfBalanceNotifiesItsOwner() {
    var suspension = new Suspension(UUID.randomUUID(), "PROVIDER_ECONOMIC_QUOTA", Instant.now(), null);
    when(store.current(any())).thenReturn(Optional.of(suspension));

    assertThrows(ProviderException.class, () -> availability.execute(personal, () -> { throw failure(true); }));

    verify(notices).keyWithoutBalance(id, suspension.id());
    verify(notices, never()).keySuspended(any(), any(), any());
  }

  @Test
  void theFailureThatSuspendsAfterRepeatedFailuresNotifiesItsOwnerWithTheEndDate() {
    var until = Instant.parse("2026-11-10T16:00:00Z");
    var suspension = new Suspension(UUID.randomUUID(), "REPEATED_FAILURES", Instant.now(), until);
    when(store.current(any())).thenReturn(Optional.of(suspension));

    assertThrows(ProviderException.class, () -> availability.execute(personal, () -> { throw failure(false); }));

    verify(notices).keySuspended(id, suspension.id(), until);
    verify(notices, never()).keyWithoutBalance(any(), any());
  }

  @Test
  void aFailureBelowTheThresholdDoesNotNotify() {
    when(store.current(any())).thenReturn(Optional.empty());

    assertThrows(ProviderException.class, () -> availability.execute(personal, () -> { throw failure(false); }));

    verifyNoInteractions(notices);
  }

  @Test
  void aPlatformKeyNeverNotifiesAnOwner() {
    var platform = new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "synthetic/path", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of("baseUrl", "https://example.invalid"), "ACTIVE",
            Instant.EPOCH));
    when(credentials.get(id)).thenReturn(Optional.of(platform));
    var enabled = new CredentialEconomicAvailability(true, store, credentials);
    enabled.setNotices(notices);

    assertThrows(ProviderException.class, () -> enabled.execute(platform, () -> { throw failure(true); }));

    verifyNoInteractions(notices);
  }

  @Test
  void aNoticeThatFailsDoesNotChangeTheErrorOfTheCall() {
    var suspension = new Suspension(UUID.randomUUID(), "PROVIDER_ECONOMIC_QUOTA", Instant.now(), null);
    when(store.current(any())).thenReturn(Optional.of(suspension));
    doThrow(new IllegalStateException("outbox caído")).when(notices).keyWithoutBalance(any(), any());

    var thrown = assertThrows(ProviderException.class,
        () -> availability.execute(personal, () -> { throw failure(true); }));

    org.junit.jupiter.api.Assertions.assertEquals("El proveedor agotó su cuota económica", thrown.getMessage());
  }

  private ProviderCredentialPort.Credential credential(UUID owner) {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "synthetic/path", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of("baseUrl", "https://example.invalid"), "ACTIVE",
            Instant.EPOCH, null, null, owner));
  }

  private ProviderException failure(boolean economic) {
    return new ProviderException("PROVIDER_HTTP_429", "safe", null,
        new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, 429, economic));
  }
}
