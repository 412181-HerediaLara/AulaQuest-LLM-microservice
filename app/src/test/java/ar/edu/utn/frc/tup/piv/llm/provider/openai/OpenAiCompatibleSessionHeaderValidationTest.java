package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Valida el campo opcional {@code sessionHeader} y su declaración en el descriptor. */
class OpenAiCompatibleSessionHeaderValidationTest {
  private final OpenAiCompatibleProviderAdapter adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper());

  @ParameterizedTest
  @ValueSource(strings = {"x bad", "x\r\nY: 1", "Authorization", "Host", "authorization", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
  void rejectsInvalidSessionHeader(String header) {
    var failure = catchThrowableOfType(() -> adapter.validate(credential(header)), ProviderException.class);
    assertThat(failure).isNotNull();
    assertThat(failure.code()).isEqualTo("INVALID_CONFIGURATION");
    assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   ", "x-opencode-session", "a"})
  void acceptsAbsentBlankOrValidSessionHeader(String header) {
    assertThatCode(() -> adapter.validate(credential(header))).doesNotThrowAnyException();
  }

  @Test
  void descriptorExposesSessionHeaderBetweenBaseUrlAndApiKey() {
    var fields = adapter.descriptor().credentialFields();
    assertThat(fields).extracting(CredentialField::key).containsExactly("baseUrl", "sessionHeader", "apiKey");
    assertThat(fields.get(1)).isEqualTo(
        new CredentialField("sessionHeader", "Header de sesión", false, false, "Opcional. Ej.: x-opencode-session"));
  }

  private static ProviderCredentialMaterial credential(String sessionHeader) {
    var configuration = new HashMap<String, String>(Map.of("baseUrl", "https://provider.invalid"));
    if (sessionHeader != null) {
      configuration.put("sessionHeader", sessionHeader);
    }
    return new ProviderCredentialMaterial("openai-compatible", configuration, Map.of("apiKey", "synthetic-test-key"));
  }
}
