package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-027 §5: el cifrado local queda detrás del puerto de secretos, sin cambiar su formato. */
class LocalEncryptedSecretStoreTest {
  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

  private static final ProviderSecretStorePort.SecretSlot SLOT =
      new ProviderSecretStorePort.SecretSlot(UUID.randomUUID(), null);

  private final EncryptedSecretService crypto = new EncryptedSecretService(KEY);

  @Test
  void destroyingALocalSecretTouchesNothingOutsideTheRow() {
    var store = new LocalEncryptedSecretStore(crypto, new ObjectMapper());
    var handle = store.store(SLOT, Map.of("apiKey", "gsk_secreto"));

    store.destroy(handle);

    assertThat(store.resolve(handle)).containsEntry("apiKey", "gsk_secreto");
  }

  @Test
  void storesTheSecretsEncryptedAndResolvesThemBack() {
    var store = new LocalEncryptedSecretStore(crypto, new ObjectMapper());

    var handle = (LocalSecret) store.store(SLOT, Map.of("apiKey", "gsk_secreto"));

    assertThat(new String(handle.encryptedSecrets(), StandardCharsets.ISO_8859_1)).doesNotContain("gsk_secreto");
    assertThat(handle.nonce()).hasSize(12);
    assertThat(store.resolve(handle)).containsExactly(Map.entry("apiKey", "gsk_secreto"));
  }

  @Test
  void keepsTheFormatOfCredentialsEncryptedBeforeThePort() {
    var legacy = crypto.encrypt("{\"apiKey\":\"vieja\"}");
    var store = new LocalEncryptedSecretStore(crypto, new ObjectMapper());

    assertThat(store.resolve(new LocalSecret(legacy.value(), legacy.nonce())))
        .containsExactly(Map.entry("apiKey", "vieja"));
  }

  @Test
  void rejectsAMissingHandle() {
    var store = new LocalEncryptedSecretStore(crypto, new ObjectMapper());

    assertThatThrownBy(() -> store.resolve(null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void secretsThatCannotBeSerializedAreRejected() throws JsonProcessingException {
    var json = mock(ObjectMapper.class);
    when(json.writeValueAsString(any())).thenThrow(new JsonProcessingException("roto") { });

    assertThatThrownBy(() -> new LocalEncryptedSecretStore(crypto, json).store(SLOT, Map.of("apiKey", "x")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("secrets inválidos");
  }

  @Test
  void decryptedContentThatIsNotJsonIsAnError() {
    var notJson = crypto.encrypt("esto no es json");
    var store = new LocalEncryptedSecretStore(crypto, new ObjectMapper());

    assertThatThrownBy(() -> store.resolve(new LocalSecret(notJson.value(), notJson.nonce())))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining("esto no es json");
  }

  @Test
  void theGatewayReadsTheSecretsOnlyThroughThePort() {
    var port = mock(ProviderSecretStorePort.class);
    when(port.resolve(any())).thenReturn(Map.of("apiKey", "desde-el-puerto"));
    var gateway = new ProviderInvocationGateway(mock(ProviderRegistry.class), port);

    var material = gateway.material(credential());

    assertThat(material.providerKey()).isEqualTo("openai-compatible");
    assertThat(material.secrets()).containsExactly(Map.entry("apiKey", "desde-el-puerto"));
    assertThat(material.configuration()).containsExactly(Map.entry("baseUrl", "https://api.groq.com/openai/v1"));
  }

  @Test
  void aSecretStoreFailureIsAnInvalidCredential() {
    var port = mock(ProviderSecretStorePort.class);
    when(port.resolve(any())).thenThrow(new IllegalStateException("no disponible"));
    var gateway = new ProviderInvocationGateway(mock(ProviderRegistry.class), port);

    assertThatThrownBy(() -> gateway.material(credential()))
        .isInstanceOfSatisfying(
            ProviderException.class, e -> assertThat(e.code()).isEqualTo("INVALID_CREDENTIAL"));
  }

  private static ProviderCredentialPort.Credential credential() {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai-compatible", "Groq"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "•••• configurada"),
        new ProviderCredentialPort.CredentialStatus(
            Map.of("baseUrl", "https://api.groq.com/openai/v1"), "ACTIVE", Instant.now()));
  }
}
