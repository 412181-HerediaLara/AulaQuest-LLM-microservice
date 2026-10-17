package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** HU 10088: la key queda en la caché antes del plazo del tutor; si falla, no corta nada. */
class VaultCredentialPrefetchTest {
  private static final UUID KEY = UUID.randomUUID();
  private static final VaultSecret SECRET = new VaultSecret("tpi/g03/llm-providers/global/" + KEY, 2);

  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final VaultCredentialPrefetch prefetch = new VaultCredentialPrefetch(credentials, secrets);

  private void stored() {
    when(credentials.get(KEY)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(KEY, "openai-compatible", "Groq"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "gsk_••••a91F", SECRET.path(), 2),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
  }

  @Test
  void theKeyIsReadFromTheStoreSoTheCallFindsItInTheCache() {
    stored();

    prefetch.prefetch(KEY);

    verify(secrets).resolve(SECRET);
  }

  @Test
  void aVaultOutageOrAnUnknownKeyNeverStopsTheCall() {
    stored();
    when(secrets.resolve(any())).thenThrow(new SecretStoreUnavailableException(new IllegalStateException("x")));
    assertThatCode(() -> prefetch.prefetch(KEY)).doesNotThrowAnyException();

    when(credentials.get(KEY)).thenThrow(new IllegalStateException("base caída"));
    assertThatCode(() -> prefetch.prefetch(KEY)).doesNotThrowAnyException();
  }

  @Test
  void withoutAKeyThereIsNothingToPrefetch() {
    prefetch.prefetch(null);

    verifyNoInteractions(credentials, secrets);
  }
}
