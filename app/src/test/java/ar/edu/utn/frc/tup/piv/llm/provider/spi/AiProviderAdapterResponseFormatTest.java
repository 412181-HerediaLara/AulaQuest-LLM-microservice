package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Los adapters que no soportan salida estructurada la ignoran. */
class AiProviderAdapterResponseFormatTest {
  @Test
  void theDefaultInvokeIgnoresTheFormatAndDelegatesToThePlainInvoke() {
    var adapter = mock(AiProviderAdapter.class, CALLS_REAL_METHODS);
    var credential = new ProviderCredentialMaterial("fake", java.util.Map.of(), java.util.Map.of());
    var invocation = new ProviderInvocation("m", "p",
        new InferenceSettings("v", null, null, null, null, false, 8), Duration.ofSeconds(1));
    var expected = new ProviderReply("ok", 1, 1, "fp");
    when(adapter.invoke(any(), any())).thenReturn(expected);

    var reply = adapter.invoke(credential, invocation, new ResponseFormat("n", "{}"));

    assertThat(reply).isSameAs(expected);
    verify(adapter).invoke(credential, invocation);
  }

  @Test
  void aResponseFormatNeedsANameAndASchema() {
    assertThatThrownBy(() -> new ResponseFormat(" ", "{}")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResponseFormat("n", null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResponseFormat("n", " ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResponseFormat(null, "{}")).isInstanceOf(IllegalArgumentException.class);
  }
}
