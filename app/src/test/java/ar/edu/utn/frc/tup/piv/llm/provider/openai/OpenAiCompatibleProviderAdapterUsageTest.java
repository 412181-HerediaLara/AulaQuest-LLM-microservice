package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderUsageContract;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;

class OpenAiCompatibleProviderAdapterUsageTest extends ProviderUsageContract {
  @Override
  protected ProviderReply invoke(Integer input, Integer output) {
    var json = new ObjectMapper();
    var body = json.createObjectNode();
    body.putArray("choices").addObject().putObject("message").put("content", "synthetic-response");
    if (input != null || output != null) {
      var usage = body.putObject("usage");
      if (input != null) {
        usage.put("prompt_tokens", input);
      }
      if (output != null) {
        usage.put("completion_tokens", output);
      }
    }
    var credential = new ProviderCredentialMaterial("synthetic", Map.of("baseUrl", "https://provider.invalid"), Map.of("apiKey", "synthetic-key"));
    var invocation = new ProviderInvocation("synthetic-model", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofSeconds(1), null, false);
    return new OpenAiCompatibleProviderAdapter(json, request -> body.toString()).invoke(credential, invocation);
  }
}
