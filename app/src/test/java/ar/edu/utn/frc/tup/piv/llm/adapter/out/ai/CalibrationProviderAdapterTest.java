package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The calibration calls the provider with the key where it really lives (ADR-027: the Vault). */
class CalibrationProviderAdapterTest {
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final CalibrationProviderAdapter adapter =
      new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials);

  private static CalibrationCredential copy() {
    return new CalibrationCredential(
        new CalibrationCredential.Identity(KEY, "openai-compatible", "Groq tutor"),
        new CalibrationCredential.Secrets(null, null, "gsk_****"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private ProviderCredentialPort.Credential invoked() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    var reply = adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5)));
    assertThat(reply.inputTokens()).isEqualTo(3);
    var sent = ArgumentCaptor.forClass(ProviderCredentialPort.Credential.class);
    verify(gateway).invoke(eq(DEPLOYMENT), sent.capture(), any());
    return sent.getValue();
  }

  @Test
  void aKeyStoredInTheVaultIsReadFromTheVault() {
    when(credentials.get(KEY)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(KEY, "openai-compatible", "Groq tutor"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "gsk_****", "tpi/g03/llm-providers/global/k", 2),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));

    assertThat(invoked().secretHandle()).isEqualTo(new VaultSecret("tpi/g03/llm-providers/global/k", 2));
  }

  @Test
  void withoutTheStoredKeyTheCalibrationCopyIsUsed() {
    when(credentials.get(KEY)).thenReturn(Optional.empty());

    assertThat(invoked().secretHandle()).isInstanceOf(LocalSecret.class);
  }
}
