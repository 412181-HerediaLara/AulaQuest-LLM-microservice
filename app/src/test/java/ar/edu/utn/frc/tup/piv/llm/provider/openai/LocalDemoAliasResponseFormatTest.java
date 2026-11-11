package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El alias del laboratorio local reenvía el formato al adapter compartido. */
class LocalDemoAliasResponseFormatTest {

  @Test
  void theAliasForwardsTheFormat() {
    var delegate = new RecordingAdapter();
    var alias = new LocalDemoOpenAiCompatibleAliasProviderAdapter("demo-local", delegate);
    var format = new ResponseFormat("response", "{\"type\":\"object\"}");

    alias.invoke(new ProviderCredentialMaterial("demo-local", Map.of(), Map.of()),
        new ProviderInvocation("model", "prompt",
            new InferenceSettings("test", null, null, null, null, false, 64), Duration.ofSeconds(1)),
        format);

    assertThat(delegate.format.get()).isSameAs(format);
  }

  /** Adapter que solo registra el formato recibido. */
  private static final class RecordingAdapter implements AiProviderAdapter {
    /** Último formato recibido. */
    private final AtomicReference<ResponseFormat> format = new AtomicReference<>();

    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor("openai-compatible", "openai-compatible", "test", List.of(),
          new ProviderCapabilities(false, false, false, false, false, false, false, false, false));
    }

    @Override
    public void validate(ProviderCredentialMaterial credential) { }

    @Override
    public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
      return List.of();
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
      return new ProviderReply("", 0, 0, null);
    }

    @Override
    public ProviderReply invoke(
        ProviderCredentialMaterial credential, ProviderInvocation invocation, ResponseFormat formatParam) {
      format.set(formatParam);
      return new ProviderReply("", 0, 0, null);
    }
  }
}
