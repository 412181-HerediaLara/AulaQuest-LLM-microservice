package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.vault.VaultException;
import org.springframework.vault.core.VaultOperations;
import org.springframework.vault.core.VaultSysOperations;
import org.springframework.vault.core.VaultVersionedKeyValueOperations;
import org.springframework.vault.support.VaultHealth;
import org.springframework.vault.support.Versioned;

/** ADR-027 §4: rutas del equipo, versiones de KV v2, caché y 503 con el Vault caído. */
class VaultSecretStoreTest {
  private static final String PREFIX = "tpi/g03/llm-providers";
  private static final UUID CREDENTIAL = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID COURSE = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID ORG_A = UUID.fromString("a1111111-1111-4111-8111-111111111111");
  private static final UUID ORG_B = UUID.fromString("b2222222-2222-4222-8222-222222222222");

  private final VaultOperations vault = mock(VaultOperations.class);
  private final VaultVersionedKeyValueOperations kv = mock(VaultVersionedKeyValueOperations.class);
  private VaultSecretStore store;

  @BeforeEach
  void setUp() {
    when(vault.opsForVersionedKeyValue("secret")).thenReturn(kv);
    store = new VaultSecretStore(vault, "secret", PREFIX + "/", new SecretCache(Duration.ofMinutes(5), Clock.systemUTC()));
  }

  @Test
  void aGlobalCredentialGoesUnderGlobalAndKeepsTheVersionVaultReturns() {
    when(kv.put(eq(PREFIX + "/global/" + CREDENTIAL), any())).thenReturn(metadata(3));

    var handle = store.store(new SecretSlot(CREDENTIAL, null), Map.of("apiKey", "gsk_secreto"));

    assertThat(handle).isEqualTo(new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 3));
  }

  @Test
  void aTeacherKeyGoesUnderItsOwner() {
    UUID owner = UUID.fromString("33333333-3333-3333-3333-333333333333");
    when(kv.put(eq(PREFIX + "/users/" + owner + "/" + CREDENTIAL), any())).thenReturn(metadata(1));

    var handle = store.store(new SecretSlot(CREDENTIAL, null, owner), Map.of("apiKey", "k"));

    assertThat(handle).isEqualTo(new VaultSecret(PREFIX + "/users/" + owner + "/" + CREDENTIAL, 1));
  }

  @Test
  void aCourseCredentialGoesUnderItsCourse() {
    when(kv.put(eq(PREFIX + "/courses/" + COURSE + "/" + CREDENTIAL), any())).thenReturn(metadata(1));

    var handle = store.store(new SecretSlot(CREDENTIAL, COURSE), Map.of("apiKey", "k"));

    assertThat(((VaultSecret) handle).path()).isEqualTo(PREFIX + "/courses/" + COURSE + "/" + CREDENTIAL);
  }



  @Test
  void aNewKeyGoesUnderItsOrganization() {
    when(kv.put(anyString(), any())).thenReturn(metadata(1));

    var global = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, null, null, ORG_A, null), Map.of("apiKey", "k"));
    var course = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, COURSE, null, ORG_A, null), Map.of("apiKey", "k"));

    assertThat(global.path()).isEqualTo(PREFIX + "/orgs/" + ORG_A + "/global/" + CREDENTIAL);
    assertThat(course.path()).isEqualTo(PREFIX + "/orgs/" + ORG_A + "/courses/" + COURSE + "/" + CREDENTIAL);
  }

  @Test
  void twoOrganizationsNeverShareAPath() {
    when(kv.put(anyString(), any())).thenReturn(metadata(1));

    var a = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, null, null, ORG_A, null), Map.of("apiKey", "k"));
    var b = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, null, null, ORG_B, null), Map.of("apiKey", "k"));

    assertThat(a.path()).isNotEqualTo(b.path());
  }

  @Test
  void aPersonalKeyStaysUnderItsOwnerWhateverTheOrganization() {
    UUID owner = UUID.fromString("33333333-3333-3333-3333-333333333333");
    when(kv.put(anyString(), any())).thenReturn(metadata(1));

    var handle = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, null, owner, ORG_A, null), Map.of("apiKey", "k"));

    assertThat(handle.path()).isEqualTo(PREFIX + "/users/" + owner + "/" + CREDENTIAL);
  }

  @Test
  void rotatingKeepsThePathOfAKeyThatAlreadyLivesInTheVault() {
    var existing = new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 2);
    when(kv.put(anyString(), any())).thenReturn(metadata(3));

    var handle = (VaultSecret) store.store(new SecretSlot(CREDENTIAL, null, null, ORG_A, existing), Map.of("apiKey", "k"));

    assertThat(handle).isEqualTo(new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 3));
  }
  @Test
  void whatWasJustWrittenIsServedFromMemory() {
    when(kv.put(anyString(), any())).thenReturn(metadata(1));
    var handle = store.store(new SecretSlot(CREDENTIAL, null), Map.of("apiKey", "k"));

    assertThat(store.resolve(handle)).containsExactly(Map.entry("apiKey", "k"));
    verify(kv, never()).get(anyString(), any(Versioned.Version.class));
  }

  @Test
  void aMissReadsThatExactVersionAndThenServesItFromMemory() {
    var handle = new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 2);
    when(kv.<Map<String, Object>>get(handle.path(), Versioned.Version.from(2)))
        .thenReturn(Versioned.create(Map.of("apiKey", "k2"), Versioned.Version.from(2)));

    assertThat(store.resolve(handle)).containsExactly(Map.entry("apiKey", "k2"));
    assertThat(store.resolve(handle)).containsExactly(Map.entry("apiKey", "k2"));
    verify(kv, org.mockito.Mockito.times(1)).get(handle.path(), Versioned.Version.from(2));
  }

  @Test
  void aVersionThatNoLongerExistsIsAnError() {
    var handle = new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 9);

    assertThatThrownBy(() -> store.resolve(handle)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anUnreachableVaultIsUnavailableForEveryOperation() {
    var handle = new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 1);
    when(kv.put(anyString(), any())).thenThrow(new VaultException("connection refused"));
    when(kv.get(anyString(), any(Versioned.Version.class))).thenThrow(new VaultException("timeout"));
    org.mockito.Mockito.doThrow(new VaultException("down")).when(vault).delete(anyString());

    assertThatThrownBy(() -> store.store(new SecretSlot(CREDENTIAL, null), Map.of("apiKey", "k")))
        .isInstanceOf(SecretStoreUnavailableException.class)
        .hasMessageNotContaining("k");
    assertThatThrownBy(() -> store.resolve(handle)).isInstanceOf(SecretStoreUnavailableException.class);
    assertThatThrownBy(() -> store.destroy(handle)).isInstanceOf(SecretStoreUnavailableException.class);
  }

  @Test
  void destroyingDeletesEveryVersionThroughTheMetadataPath() {
    var handle = new VaultSecret(PREFIX + "/global/" + CREDENTIAL, 4);

    store.destroy(handle);

    verify(vault).delete("secret/metadata/" + PREFIX + "/global/" + CREDENTIAL);
  }

  @Test
  void onlyVaultSecretsAreAccepted() {
    var local = new LocalSecret(new byte[] {1}, new byte[] {2});

    assertThatThrownBy(() -> store.resolve(local)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> store.destroy(local)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void reachableMeansInitializedAndUnsealed() {
    VaultSysOperations sys = mock(VaultSysOperations.class);
    VaultHealth health = mock(VaultHealth.class);
    when(vault.opsForSys()).thenReturn(sys);
    when(sys.health()).thenReturn(health);
    when(health.isInitialized()).thenReturn(true);

    when(health.isSealed()).thenReturn(false);
    assertThat(store.reachable()).isTrue();

    when(health.isSealed()).thenReturn(true);
    assertThat(store.reachable()).isFalse();

    when(sys.health()).thenThrow(new VaultException("down"));
    assertThat(store.reachable()).isFalse();
  }

  private static Versioned.Metadata metadata(int version) {
    return Versioned.Metadata.builder().version(Versioned.Version.from(version)).createdAt(java.time.Instant.now()).build();
  }
}
