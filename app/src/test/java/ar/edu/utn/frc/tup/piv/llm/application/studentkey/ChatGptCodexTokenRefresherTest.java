package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Tokens;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialRefreshLockPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/** Refresco del token de la cuenta de ChatGPT: vigencia, rotación, falla de
 * credencial y serialización entre dos hilos. */
class ChatGptCodexTokenRefresherTest {
  private static final UUID CREDENTIAL_ID = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID OWNER = UUID.randomUUID();
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC);
  private static final Duration SKEW = Duration.ofMinutes(10);

  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderCredentialAdminPort admin = mock(ProviderCredentialAdminPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final ChatGptCodexAuthPort auth = mock(ChatGptCodexAuthPort.class);
  private final CredentialRefreshLockPort lock = mock(CredentialRefreshLockPort.class);

  private ChatGptCodexTokenRefresher refresher() {
    return new ChatGptCodexTokenRefresher(
        new ChatGptCodexTokenRefresher.Ports(credentials, admin, secrets, keys, auth, lock),
        mock(PlatformTransactionManager.class), CLOCK, SKEW);
  }

  @Test
  void aTokenThatIsStillFreshIsNotRefreshed() {
    Credential credential = credential(1);
    Map<String, String> current = secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(3600));
    when(secrets.resolve(credential.secretHandle())).thenReturn(current);

    Map<String, String> result = refresher().refreshIfNeeded(credential);

    assertThat(result).isEqualTo(current);
    verifyNoInteractions(auth);
    verify(secrets, never()).store(any(), anyMap());
  }

  @Test
  void aTokenAboutToExpireIsRefreshedAndRotated() {
    Credential credential = credential(1);
    Map<String, String> current = secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60));
    when(secrets.resolve(credential.secretHandle())).thenReturn(current);
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(auth.refresh("old-refresh"))
        .thenReturn(new Tokens("new-access", "new-refresh", "account-2", "pro", 600));
    SecretHandle rotated = new VaultSecret("codex/credential", 2);
    when(secrets.store(any(), anyMap())).thenReturn(rotated);
    when(keys.find(ORGANIZATION, OWNER, "chatgpt-codex")).thenReturn(Optional.of(storedKey()));

    Map<String, String> result = refresher().refreshIfNeeded(credential);

    assertThat(result)
        .containsEntry(ChatGptCodexTokenRefresher.ACCESS_TOKEN, "new-access")
        .containsEntry(ChatGptCodexTokenRefresher.REFRESH_TOKEN, "new-refresh")
        .containsEntry(ChatGptCodexTokenRefresher.ACCOUNT_ID, "account-2");
    assertThat(Long.parseLong(result.get(ChatGptCodexTokenRefresher.EXPIRES_AT)))
        .isEqualTo(CLOCK.millis() + 600_000L);
    verify(admin).rotate(eq(CREDENTIAL_ID), eq(rotated), eq("ChatGPT · pro"), eq(OWNER));
    verify(keys).markRotated(any(), eq("byok-v1"), any());
  }

  @Test
  void aRejectedRefreshBecomesAccessDenied() {
    Credential credential = credential(1);
    when(secrets.resolve(credential.secretHandle()))
        .thenReturn(secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60)));
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(auth.refresh("old-refresh")).thenThrow(new ProviderException("CHATGPT_CODEX_REFRESH_REJECTED", "rechazado",
        null, ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED)));

    assertThatThrownBy(() -> refresher().refreshIfNeeded(credential))
        .isInstanceOfSatisfying(ProviderException.class, failure ->
            assertThat(failure.category()).isEqualTo(ProviderFailureCategory.ACCESS_DENIED));
    verify(secrets, never()).store(any(), anyMap());
  }

  @Test
  void twoConcurrentRefreshesRotateOnlyOnce() throws Exception {
    AtomicReference<Credential> currentCredential = new AtomicReference<>(credential(1));
    AtomicReference<Map<String, String>> currentSecrets = new AtomicReference<>(
        secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60)));
    AtomicInteger refreshes = new AtomicInteger();
    when(secrets.resolve(any())).thenAnswer(invocation -> currentSecrets.get());
    when(credentials.get(CREDENTIAL_ID)).thenAnswer(invocation -> Optional.of(currentCredential.get()));
    when(auth.refresh(any())).thenAnswer(invocation -> {
      refreshes.incrementAndGet();
      Thread.sleep(50);
      return new Tokens("new-access", "new-refresh", "account-2", "pro", 600);
    });
    when(secrets.store(any(), anyMap())).thenAnswer(invocation -> {
      currentSecrets.set(invocation.getArgument(1));
      currentCredential.set(credential(2));
      return new VaultSecret("codex/credential", 2);
    });
    when(keys.find(any(), any(), any())).thenReturn(Optional.empty());
    ChatGptCodexTokenRefresher refresher = refresher();
    Credential initial = currentCredential.get();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(2);
    for (int i = 0; i < 2; i++) {
      pool.submit(() -> {
        try {
          start.await();
          refresher.refreshIfNeeded(initial);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        } finally {
          done.countDown();
        }
      });
    }
    start.countDown();
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    pool.shutdownNow();

    assertThat(refreshes.get()).isEqualTo(1);
  }

  @Test
  void aFailedPersistenceIsRetriedAndReturnsTheNewSecrets() {
    Credential credential = credential(1);
    when(secrets.resolve(credential.secretHandle()))
        .thenReturn(secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60)));
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(auth.refresh("old-refresh"))
        .thenReturn(new Tokens("new-access", "new-refresh", "account-2", "pro", 600));
    SecretHandle rotated = new VaultSecret("codex/credential", 2);
    when(secrets.store(any(), anyMap())).thenReturn(rotated);
    doThrow(new IllegalStateException("base no disponible")).doNothing()
        .when(admin).rotate(any(), any(), any(), any());

    Map<String, String> result = refresher().refreshIfNeeded(credential);

    assertThat(result)
        .containsEntry(ChatGptCodexTokenRefresher.ACCESS_TOKEN, "new-access")
        .containsEntry(ChatGptCodexTokenRefresher.REFRESH_TOKEN, "new-refresh");
    verify(admin, times(2)).rotate(eq(CREDENTIAL_ID), eq(rotated), eq("ChatGPT · pro"), eq(OWNER));
    verify(secrets, times(1)).store(any(), anyMap());
  }

  @Test
  void aPersistenceThatAlwaysFailsRejectsTheAccountAfterStoringTheSecret() {
    Credential credential = credential(1);
    when(secrets.resolve(credential.secretHandle()))
        .thenReturn(secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60)));
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(auth.refresh("old-refresh"))
        .thenReturn(new Tokens("new-access", "new-refresh", "account-2", "pro", 600));
    when(secrets.store(any(), anyMap())).thenReturn(new VaultSecret("codex/credential", 2));
    doThrow(new IllegalStateException("base no disponible"))
        .when(admin).rotate(any(), any(), any(), any());

    assertThatThrownBy(() -> refresher().refreshIfNeeded(credential))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("CHATGPT_CODEX_REFRESH_REJECTED");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.ACCESS_DENIED);
        });
    verify(secrets, times(1)).store(any(), anyMap());
    verify(admin, times(3)).rotate(any(), any(), any(), any());
  }

  @Test
  void aFailedRefreshReturnsTheSecretsAnotherInstanceAlreadyRotated() {
    Credential credential = credential(1);
    Map<String, String> current = secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60));
    Map<String, String> rotated = secretsFor("new-access", "new-refresh", CLOCK.instant().plusSeconds(3600));
    when(secrets.resolve(any())).thenReturn(current, current, rotated);
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(auth.refresh("old-refresh")).thenThrow(new ProviderException("CHATGPT_CODEX_REFRESH_REJECTED", "rechazado",
        null, ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED)));

    Map<String, String> result = refresher().refreshIfNeeded(credential);

    assertThat(result).isEqualTo(rotated);
    verify(secrets, never()).store(any(), anyMap());
  }

  @Test
  void noTransactionIsOpenWhileTheProviderRefreshes() {
    Credential credential = credential(1);
    when(secrets.resolve(credential.secretHandle()))
        .thenReturn(secretsFor("old-access", "old-refresh", CLOCK.instant().plusSeconds(60)));
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(credential));
    when(secrets.store(any(), anyMap())).thenReturn(new VaultSecret("codex/credential", 2));
    AtomicInteger openTransactions = new AtomicInteger();
    AtomicInteger begunTransactions = new AtomicInteger();
    when(auth.refresh("old-refresh")).thenAnswer(invocation -> {
      assertThat(openTransactions.get()).isZero();
      return new Tokens("new-access", "new-refresh", "account-2", "pro", 600);
    });
    ChatGptCodexTokenRefresher refresher = new ChatGptCodexTokenRefresher(
        new ChatGptCodexTokenRefresher.Ports(credentials, admin, secrets, keys, auth, lock),
        countingTransactions(openTransactions, begunTransactions), CLOCK, SKEW);

    refresher.refreshIfNeeded(credential);

    assertThat(begunTransactions.get()).isEqualTo(2);
  }

  private static PlatformTransactionManager countingTransactions(AtomicInteger open, AtomicInteger begun) {
    PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenAnswer(invocation -> {
      open.incrementAndGet();
      begun.incrementAndGet();
      return mock(TransactionStatus.class);
    });
    doAnswer(invocation -> {
      open.decrementAndGet();
      return null;
    }).when(manager).commit(any());
    doAnswer(invocation -> {
      open.decrementAndGet();
      return null;
    }).when(manager).rollback(any());
    return manager;
  }

  private static Credential credential(int version) {
    Instant now = CLOCK.instant();
    return new Credential(new CredentialIdentity(CREDENTIAL_ID, "chatgpt-codex", "ChatGPT", ORGANIZATION, "STUDENT"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "ChatGPT", "codex/credential", version),
        new CredentialStatus(Map.of("baseUrl", "https://chatgpt.example/backend-api/codex"), "ACTIVE", now,
            null, null, OWNER));
  }

  private static Map<String, String> secretsFor(String access, String refresh, Instant expiresAt) {
    return Map.of(ChatGptCodexTokenRefresher.ACCESS_TOKEN, access,
        ChatGptCodexTokenRefresher.REFRESH_TOKEN, refresh,
        ChatGptCodexTokenRefresher.ACCOUNT_ID, "account-1",
        ChatGptCodexTokenRefresher.EXPIRES_AT, String.valueOf(expiresAt.toEpochMilli()));
  }

  private static StoredKey storedKey() {
    Instant now = CLOCK.instant();
    return new StoredKey(UUID.randomUUID(), ORGANIZATION, OWNER, "chatgpt-codex", CREDENTIAL_ID, "ACTIVE", null,
        null, "byok-v1", now, now, now, now, "ChatGPT", 1, 0, 1, null);
  }
}
