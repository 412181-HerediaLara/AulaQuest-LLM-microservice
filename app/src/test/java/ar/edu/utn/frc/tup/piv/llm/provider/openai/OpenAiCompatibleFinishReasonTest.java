package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** finish_reason de la API compatible con OpenAI, normalizado en la SPI. */
class OpenAiCompatibleFinishReasonTest {
  private static FinishReason finishOf(String reason) {
    var json = new ObjectMapper();
    var body = json.createObjectNode();
    var choice = body.putArray("choices").addObject();
    choice.putObject("message").put("content", "synthetic-response");
    if (reason != null) {
      choice.put("finish_reason", reason);
    }
    var credential = new ProviderCredentialMaterial("synthetic",
        Map.of("baseUrl", "https://provider.invalid"), Map.of("apiKey", "synthetic-key"));
    var invocation = new ProviderInvocation("synthetic-model", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofSeconds(1), null, false);
    return new OpenAiCompatibleProviderAdapter(json, request -> body.toString())
        .invoke(credential, invocation).finishReason();
  }

  @Test
  void mapsTheReportedFinishReason() {
    assertThat(finishOf("stop")).isEqualTo(FinishReason.STOP);
    assertThat(finishOf("length")).isEqualTo(FinishReason.LENGTH);
    assertThat(finishOf("content_filter")).isEqualTo(FinishReason.BLOCKED);
  }

  @Test
  void anUnmappedOrMissingFinishReasonIsUnknown() {
    assertThat(finishOf("function_call")).isEqualTo(FinishReason.UNKNOWN);
    assertThat(finishOf("tool_calls")).isEqualTo(FinishReason.TOOL_USE);
    assertThat(finishOf(" ")).isEqualTo(FinishReason.UNKNOWN);
    assertThat(finishOf(null)).isEqualTo(FinishReason.UNKNOWN);
  }
}
