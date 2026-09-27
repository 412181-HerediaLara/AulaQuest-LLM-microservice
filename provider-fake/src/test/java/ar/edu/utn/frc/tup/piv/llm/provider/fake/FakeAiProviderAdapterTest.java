package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class FakeAiProviderAdapterTest {
  private final FakeProviderAdapter adapter = new FakeProviderAdapter(new ObjectMapper());
  private final ProviderCredentialMaterial credential =
      new ProviderCredentialMaterial("fake", Map.of(), Map.of());
  private final InferenceSettings settings = new InferenceSettings("test", null, null, null, null, false, 512);

  @Test
  void validTutorModelIsDeterministic() {
    var invocation = invocation(FakeProviderAdapter.TUTOR_VALID_MODEL_ID, "system\n\n¿Cómo empiezo?");

    var first = adapter.invoke(credential, invocation);
    var second = adapter.invoke(credential, invocation);

    assertThat(first.text()).isNotBlank().isEqualTo(second.text());
    assertThat(first.providerFingerprint()).isEqualTo("fake:fake-tutor-valid");
  }

  @Test
  void invalidTutorModelReturnsOutOfSchemaContent() {
    var reply = adapter.invoke(credential, invocation(FakeProviderAdapter.TUTOR_INVALID_MODEL_ID, "pregunta"));

    assertThat(reply.text()).isBlank();
  }

  @Test
  void slowTutorModelIntroducesAControlledDelay() {
    long started = System.currentTimeMillis();

    var reply = adapter.invoke(credential, invocation(FakeProviderAdapter.TUTOR_SLOW_MODEL_ID, "pregunta"));

    assertThat(System.currentTimeMillis() - started).isGreaterThanOrEqualTo(200);
    assertThat(reply.text()).isNotBlank();
  }

  @Test
  void slowTutorModelReassertsInterruption() throws Exception {
    var thrown = new AtomicReference<Throwable>();
    var interrupted = new AtomicBoolean();
    var thread = new Thread(() -> {
      try {
        adapter.invoke(credential, invocation(FakeProviderAdapter.TUTOR_SLOW_MODEL_ID, "pregunta"));
      } catch (Throwable error) {
        thrown.set(error);
        interrupted.set(Thread.currentThread().isInterrupted());
      }
    });

    thread.start();
    thread.interrupt();
    thread.join(1000);

    assertThat(thread.isAlive()).isFalse();
    assertThat(thrown.get()).isInstanceOf(ProviderException.class).hasMessageContaining("interrumpida");
    assertThat(interrupted).isTrue();
  }

  @Test
  void unknownModelsFailExplicitly() {
    assertThatThrownBy(() -> adapter.invoke(credential, invocation("otro", "pregunta")))
        .isInstanceOf(ProviderException.class)
        .hasMessageContaining("Modelo fake no soportado");
  }

  @Test
  void validateRejectsNonFakeCredentials() {
    var real = new ProviderCredentialMaterial("openai-compatible", Map.of(), Map.of());

    assertThatThrownBy(() -> adapter.validate(real))
        .isInstanceOf(ProviderException.class)
        .hasMessageContaining("provider_key=fake");
  }

  private ProviderInvocation invocation(String modelId, String prompt) {
    return new ProviderInvocation(modelId, prompt, settings, Duration.ofSeconds(1));
  }
}
