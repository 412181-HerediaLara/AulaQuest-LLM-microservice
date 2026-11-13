package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ProviderCredentialMaterialTest {
  @Test
  void redactsSecretsInRepresentationAndExceptionMessages() {
    String sentinel = "secret-sentinel-123";
    var material = new ProviderCredentialMaterial("provider", Map.of("region", "local"),
        Map.of("apiKey", sentinel, "token", "another-secret"));

    assertThat(material.toString()).contains("provider", "region", "[REDACTED]")
        .doesNotContain(sentinel, "another-secret");
    assertThat(new IllegalStateException("Invalid material: " + material).getMessage())
        .doesNotContain(sentinel, "another-secret");
    assertThat(material.secret("apiKey")).isEqualTo(sentinel);
  }
}
