package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El envoltorio del control de direcciones reenvía el formato y lo sigue
 * controlando antes de conectar. */
class EndpointGuardedProviderAdapterResponseFormatTest {
  private static final ResponseFormat FORMAT = new ResponseFormat("response", "{\"type\":\"object\"}");

  private static ProviderInvocation invocation() {
    return new ProviderInvocation("model", "prompt",
        new InferenceSettings("test", null, null, null, null, false, 64), Duration.ofSeconds(1));
  }

  private static ProviderCredentialMaterial withUrl(String url) {
    return new ProviderCredentialMaterial("recording", Map.of("baseUrl", url), Map.of("apiKey", "x"));
  }

  @Test
  void theFormatReachesTheDelegate() {
    var delegate = new RecordingAdapter();
    var guarded = new EndpointGuardedProviderAdapter(delegate, ProviderEndpointGuard.strict());

    guarded.invoke(withUrl("https://api.example.com/v1"), invocation(), FORMAT);

    assertThat(delegate.format.get()).isSameAs(FORMAT);
  }

  @Test
  void anInternalAddressIsRejectedBeforeCallingTheDelegate() {
    var delegate = new RecordingAdapter();
    var guarded = new EndpointGuardedProviderAdapter(delegate, ProviderEndpointGuard.strict());

    assertThatThrownBy(() -> guarded.invoke(withUrl("http://127.0.0.1:8080/v1"), invocation(), FORMAT))
        .isInstanceOf(ProviderException.class);
    assertThat(delegate.format.get()).isNull();
  }

  /** Adapter que solo registra el formato recibido. */
  private static final class RecordingAdapter implements AiProviderAdapter {
    /** Último formato recibido. */
    private final AtomicReference<ResponseFormat> format = new AtomicReference<>();

    @Override
    public ProviderDescriptor descriptor() {
      return new ProviderDescriptor("recording", "recording", "test", List.of(),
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
