package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Una key de docente no tiene curso, pero tampoco es global (HU 10110). */
class ProviderCredentialScopeNameTest {
  private static ProviderCredentialPort.Credential credential(UUID course, UUID owner) {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "Groq A"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/x", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), course, null, owner));
  }

  @Test
  void theScopeNameMatchesTheDatabaseEnum() {
    assertThat(credential(null, null).scopeName()).isEqualTo("GLOBAL");
    assertThat(credential(UUID.randomUUID(), null).scopeName()).isEqualTo("COURSE");
    assertThat(credential(null, UUID.randomUUID()).scopeName()).isEqualTo("USER");
  }
}
