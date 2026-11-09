package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply.FinishReason;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** stop_reason de Anthropic, normalizado en la SPI. */
class AnthropicFinishReasonTest {
  private static FinishReason finishOf(String reason) {
    var json = new ObjectMapper();
    var body = json.createObjectNode();
    body.putArray("content").addObject().put("text", "synthetic-response");
    if (reason != null) {
      body.put("stop_reason", reason);
    }
    var credential = new ProviderCredentialMaterial("synthetic", Map.of(), Map.of("apiKey", "synthetic-key"));
    var invocation = new ProviderInvocation("synthetic-model", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofSeconds(1), null, false);
    return new AnthropicProviderAdapter(json, request -> body.toString())
        .invoke(credential, invocation).finishReason();
  }

  @Test
  void mapsTheReportedStopReason() {
    assertThat(finishOf("end_turn")).isEqualTo(FinishReason.STOP);
    assertThat(finishOf("stop_sequence")).isEqualTo(FinishReason.STOP);
    assertThat(finishOf("max_tokens")).isEqualTo(FinishReason.LENGTH);
    assertThat(finishOf("refusal")).isEqualTo(FinishReason.BLOCKED);
  }

  @Test
  void anUnmappedOrMissingStopReasonIsUnknown() {
    assertThat(finishOf("pause_turn")).isEqualTo(FinishReason.UNKNOWN);
    assertThat(finishOf("tool_use")).isEqualTo(FinishReason.TOOL_USE);
    assertThat(finishOf(null)).isEqualTo(FinishReason.UNKNOWN);
  }
}
