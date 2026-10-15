package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.RoutingSecretStore;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-027: al arrancar, las keys que siguen cifradas en la base pasan al Vault. */
class LegacyCredentialSecretsMigrationTest {
  private final ProviderCredentialRepository repository = mock(ProviderCredentialRepository.class);
  private final RoutingSecretStore secrets = mock(RoutingSecretStore.class);
  private final LegacyCredentialSecretsMigration migration = new LegacyCredentialSecretsMigration(repository, secrets);

  private static Credential local(UUID id, UUID course) {
    return new Credential(
        new CredentialIdentity(id, "openai-compatible", "Groq tutor"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "•••• configurada"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now(), course, null));
  }

  @Test
  void movesEachLocalKeyToTheVaultAtTheSamePlaceItsCourseWouldUse() {
    UUID global = UUID.randomUUID();
    UUID ofCourse = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(secrets.writesToVault()).thenReturn(true);
    when(repository.localSecretCredentialIds()).thenReturn(List.of(global, ofCourse));
    when(repository.get(global)).thenReturn(Optional.of(local(global, null)));
    when(repository.get(ofCourse)).thenReturn(Optional.of(local(ofCourse, course)));
    when(secrets.resolve(any(LocalSecret.class))).thenReturn(Map.of("apiKey", "k"));
    when(secrets.store(new SecretSlot(global, null), Map.of("apiKey", "k"))).thenReturn(new VaultSecret("g", 1));
    when(secrets.store(new SecretSlot(ofCourse, course), Map.of("apiKey", "k"))).thenReturn(new VaultSecret("c", 1));
    when(repository.moveSecretToVault(any(), any())).thenReturn(true);

    assertThat(migration.migrate()).isEqualTo(2);
    verify(repository).moveSecretToVault(global, new VaultSecret("g", 1));
    verify(repository).moveSecretToVault(ofCourse, new VaultSecret("c", 1));
  }

  @Test
  void doesNothingWhenKeysAreNotWrittenToTheVault() {
    when(secrets.writesToVault()).thenReturn(false);

    assertThat(migration.migrate()).isZero();
    verify(repository, never()).localSecretCredentialIds();
  }

  @Test
  void stopsWhenTheVaultIsDownAndRetriesOnTheNextStart() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    when(secrets.writesToVault()).thenReturn(true);
    when(repository.localSecretCredentialIds()).thenReturn(List.of(first, second));
    when(repository.get(first)).thenReturn(Optional.of(local(first, null)));
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "k"));
    when(secrets.store(any(), any())).thenThrow(new SecretStoreUnavailableException(new RuntimeException("down")));

    assertThat(migration.migrate()).isZero();
    verify(repository, never()).get(second);
  }

  @Test
  void aKeyThatCannotBeDecryptedIsSkippedAndTheRestContinue() {
    UUID broken = UUID.randomUUID();
    UUID fine = UUID.randomUUID();
    when(secrets.writesToVault()).thenReturn(true);
    when(repository.localSecretCredentialIds()).thenReturn(List.of(broken, fine, UUID.randomUUID()));
    when(repository.get(broken)).thenReturn(Optional.of(local(broken, null)));
    when(repository.get(fine)).thenReturn(Optional.of(local(fine, null)));
    when(secrets.resolve(any()))
        .thenThrow(new IllegalStateException("No se pudo descifrar la credencial"))
        .thenReturn(Map.of("apiKey", "k"));
    when(secrets.store(any(), any())).thenReturn(new VaultSecret("f", 1));
    when(repository.moveSecretToVault(fine, new VaultSecret("f", 1))).thenReturn(false);

    assertThat(migration.migrate()).isZero();
    verify(repository).moveSecretToVault(fine, new VaultSecret("f", 1));
  }
}
