package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CredentialEconomicAvailabilityTest {
  private final UUID id = UUID.randomUUID();
  private final ProviderCredentialPort.Credential credential = credential(id, 1);
  private final CredentialEconomicAvailabilityPort store = mock(CredentialEconomicAvailabilityPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final CredentialEconomicAvailability availability = new CredentialEconomicAvailability(true, store, credentials);
  private final CallerIdentity actor = CallerIdentity.ofUser(UUID.randomUUID(), "request", "trace");

  @BeforeEach
  void fixture() {
    when(credentials.get(id)).thenReturn(Optional.of(credential));
    when(store.suspension(any())).thenReturn(Optional.empty());
  }

  @Test
  void offDoesNotReadOrWriteAvailability() {
    var disabled = new CredentialEconomicAvailability(false, store, credentials);
    assertEquals("legacy", disabled.execute(credential, () -> "legacy"));
    assertTrue(disabled.permits(id));
    assertEquals("probe", disabled.administrativeProbe(credential, actor, () -> "probe"));
    verifyNoInteractions(store, credentials);
  }

  @Test
  void suspendedKeyNeverInvokesAndDoesNotSuspendOtherKeys() {
    when(store.suspension(any())).thenReturn(Optional.of(UUID.randomUUID()));
    var calls = new AtomicInteger();
    assertFalse(availability.permits(id));
    assertThrows(ProviderException.class, () -> availability.execute(credential, calls::incrementAndGet));
    assertEquals(0, calls.get());
    verify(store, never()).suspend(any());
  }

  @Test
  void rateLimitDoesNotSuspendButExplicitQuotaDoes() {
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> { throw failure(false); }));
    verify(store, never()).suspend(any());
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> { throw failure(true); }));
    verify(store).suspend(new CredentialEconomicAvailabilityPort.Key(id, CredentialRevision.of(credential)));
  }

  @Test
  void onlyExplicitInferenceCanBypassAndReopenTheObservedSuspension() {
    UUID suspension = UUID.randomUUID();
    when(store.suspension(any())).thenReturn(Optional.of(suspension));
    when(store.reopen(any(), any(), any())).thenReturn(true);
    var result = availability.administrativeProbe(credential, actor, () -> availability.execute(credential, () -> "real-inference"));
    assertEquals("real-inference", result);
    verify(store).reopen(new CredentialEconomicAvailabilityPort.Key(id, CredentialRevision.of(credential)), suspension, actor);
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> "not-authorized"));
  }

  @Test
  void probeFailsWhenTheSuspensionChangedBeforeReopening() {
    when(store.suspension(any())).thenReturn(Optional.of(UUID.randomUUID()));
    when(store.reopen(any(), any(), any())).thenReturn(false);
    var failure = assertThrows(ProviderException.class, () -> availability.administrativeProbe(credential, actor,
        () -> availability.execute(credential, () -> "real-inference")));
    assertEquals("CREDENTIAL_ECONOMICALLY_SUSPENDED", failure.code());
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> "still-suspended"));
  }

  @Test
  void failedProbeRestoresTheScopeAndNeverReopens() {
    when(store.suspension(any())).thenReturn(Optional.of(UUID.randomUUID()));
    assertThrows(ProviderException.class, () -> availability.administrativeProbe(credential, actor,
        () -> availability.execute(credential, () -> { throw failure(true); })));
    verify(store, never()).reopen(any(), any(), any());
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> "blocked"));
  }

  @Test
  void rotationChangesIdentityAndAStalePreparedCredentialCannotDispatch() {
    var rotated = credential(id, 2);
    assertNotEquals(CredentialRevision.of(credential), CredentialRevision.of(rotated));
    when(credentials.get(id)).thenReturn(Optional.of(rotated));
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> "stale"));
    assertEquals("new", availability.execute(rotated, () -> "new"));
    var first = new GatewayExecutor.Target(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR, "openai-compatible", "model", id, CredentialRevision.of(credential));
    var second = new GatewayExecutor.Target(first.function(), first.provider(), first.model(), id, CredentialRevision.of(rotated));
    assertNotEquals(first.breakerKey(), second.breakerKey());
  }

  @Test
  void independentExecutorsResolveTheCurrentRevisionAndNeverRewriteACapturedOne() {
    var firstReplica = new GatewayTargetRevision(credentials);
    var secondReplica = new GatewayTargetRevision(credentials);
    var target = new GatewayExecutor.Target(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR,
        "openai-compatible", "model", id);
    var spec = new GatewayExecutor.Spec<String>(target, null, null);
    var before = firstReplica.resolve(spec);
    assertEquals(CredentialRevision.of(credential), before.target().revision());
    assertEquals(before.target().breakerKey(), secondReplica.resolve(spec).target().breakerKey());
    when(credentials.get(id)).thenReturn(Optional.of(credential(id, 2)));
    var after = secondReplica.resolve(spec);
    assertNotEquals(before.target().breakerKey(), after.target().breakerKey());
    assertEquals(before, firstReplica.resolve(before));
    assertEquals(spec, new GatewayTargetRevision(null).resolve(spec));
  }

  @Test
  void theBreakerKeyOfATargetCarriesTheSameRevisionAsTheCall() {
    var revisions = new GatewayTargetRevision(credentials);
    var target = new GatewayExecutor.Target(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR,
        "openai-compatible", "model", id);
    var resolved = revisions.resolve(new GatewayExecutor.Spec<String>(target, null, null)).target();
    assertEquals(resolved, revisions.withRevision(target));
    assertEquals(resolved, revisions.withRevision(resolved));
    assertEquals(target, new GatewayTargetRevision(null).withRevision(target));
    var keyless = new GatewayExecutor.Target(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR,
        "openai-compatible", "model", null);
    assertEquals(keyless, revisions.withRevision(keyless));
  }

  @Test
  void revisionChangingDuringProbeOrMissingActorNeverReopens() {
    when(store.suspension(any())).thenReturn(Optional.of(UUID.randomUUID()));
    assertThrows(IllegalArgumentException.class, () -> availability.administrativeProbe(credential, null, () -> "no"));
    assertThrows(ProviderException.class, () -> availability.administrativeProbe(credential, actor, () -> {
      when(credentials.get(id)).thenReturn(Optional.of(credential(id, 2)));
      return "late-success";
    }));
    verify(store, never()).reopen(any(), any(), any());
  }

  // D5: la key personal de un docente se cuida aunque el interruptor de la plataforma esté apagado.
  @Test
  void aPersonalKeyIsGuardedEvenWithTheSwitchOffAndCountsFailuresAndSuccesses() {
    var teacher = UUID.randomUUID();
    var personal = personalCredential(teacher);
    when(credentials.get(id)).thenReturn(Optional.of(personal));
    var off = new CredentialEconomicAvailability(false, store, credentials, 2, 5, 20);
    var key = new CredentialEconomicAvailabilityPort.Key(id, CredentialRevision.of(personal));

    assertEquals("ok", off.execute(personal, () -> "ok"));
    verify(store).recordSuccess(key);
    assertThrows(ProviderException.class, () -> off.execute(personal, () -> { throw failure(false); }));
    verify(store).recordFailure(key, new CredentialEconomicAvailabilityPort.FailurePolicy(2,
        java.time.Duration.ofMinutes(5), java.time.Duration.ofMinutes(20)));
    assertTrue(off.permitsPersonal(id));
    when(store.suspension(any())).thenReturn(Optional.of(UUID.randomUUID()));
    assertFalse(off.permitsPersonal(id));
    var calls = new AtomicInteger();
    assertThrows(ProviderException.class, () -> off.execute(personal, calls::incrementAndGet));
    assertEquals(0, calls.get());
  }

  @Test
  void aPlatformKeyNeverCountsFailuresAndAnEconomicFailureOfAPersonalKeyIsAQuotaSuspensionNotACount() {
    assertThrows(ProviderException.class, () -> availability.execute(credential, () -> { throw failure(false); }));
    verify(store, never()).recordFailure(any(), any());
    assertEquals("ok", availability.execute(credential, () -> "ok"));
    verify(store, never()).recordSuccess(any());

    var personal = personalCredential(UUID.randomUUID());
    when(credentials.get(id)).thenReturn(Optional.of(personal));
    assertThrows(ProviderException.class, () -> availability.execute(personal, () -> { throw failure(true); }));
    verify(store).suspend(new CredentialEconomicAvailabilityPort.Key(id, CredentialRevision.of(personal)));
    verify(store, never()).recordFailure(any(), any());
  }

  @Test
  void theProbeOfAPersonalKeyResetsItsFailureCountAndTheSuspensionIsReportedOnlyForPersonalKeys() {
    var personal = personalCredential(UUID.randomUUID());
    when(credentials.get(id)).thenReturn(Optional.of(personal));
    var key = new CredentialEconomicAvailabilityPort.Key(id, CredentialRevision.of(personal));
    var until = Instant.parse("2026-10-24T15:00:00Z");
    var suspension = new CredentialEconomicAvailabilityPort.Suspension(UUID.randomUUID(), "REPEATED_FAILURES",
        Instant.parse("2026-10-24T14:50:00Z"), until);
    when(store.current(key)).thenReturn(Optional.of(suspension));
    var off = new CredentialEconomicAvailability(false, store, credentials);

    assertEquals("probe", off.administrativeProbe(personal, actor, () -> "probe"));
    verify(store).recordSuccess(key);
    assertEquals(Optional.of(suspension), off.suspensionOf(id));
    when(credentials.get(id)).thenReturn(Optional.of(credential));
    assertEquals(Optional.empty(), off.suspensionOf(id));
  }

  private ProviderCredentialPort.Credential personalCredential(UUID owner) {
    return new ProviderCredentialPort.Credential(new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "synthetic/path", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of("baseUrl", "https://example.invalid"), "ACTIVE", Instant.EPOCH,
            null, null, owner));
  }

  private ProviderCredentialPort.Credential credential(UUID credentialId, int version) {
    return new ProviderCredentialPort.Credential(new ProviderCredentialPort.CredentialIdentity(credentialId, "openai-compatible", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "synthetic/path", version),
        new ProviderCredentialPort.CredentialStatus(Map.of("baseUrl", "https://example.invalid"), "ACTIVE", Instant.EPOCH));
  }

  private ProviderException failure(boolean economic) {
    return new ProviderException("PROVIDER_HTTP_429", "safe", null,
        new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, 429, economic));
  }
}
