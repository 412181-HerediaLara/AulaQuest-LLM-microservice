package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** HU 10086 (fusible por key) y HU 10088 (Vault caído): el Gateway sabe con qué key llama. */
class GatewayKeyAttributionTest {
  private static final String OPENAI_COMPATIBLE = "openai-compatible";
  private static final GatewayPolicy TWO_FAILURES_OPEN =
      new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofMinutes(1));

  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final GatewayExecutor executor = new GatewayExecutor(TWO_FAILURES_OPEN, new GatewayBudget(), usage);

  private static GatewayExecutor.Spec<String> spec(UUID key, Supplier<String> call) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.MODERATOR, OPENAI_COMPATIBLE, "gpt-oss-120b", key),
        new GatewayExecutor.Execution<>(10, Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(call, result -> new int[] {10, 5}, result -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "falló", IllegalStateException::new, false));
  }

  @Test
  void theBreakerKeyIsTheKeyWhenItIsKnownAndTheProviderOtherwise() {
    UUID key = UUID.randomUUID();

    assertThat(new GatewayExecutor.Target(ModelFunction.TUTOR, "Groq", "m", key).breakerKey())
        .isEqualTo("groq:" + key);
    assertThat(new GatewayExecutor.Target(ModelFunction.TUTOR, "Groq", "m").breakerKey()).isEqualTo("groq");
    assertThat(new GatewayExecutor.Target(ModelFunction.TUTOR, null, "m").breakerKey()).isEmpty();
  }

  @Test
  void aBrokenKeyDoesNotLeaveTheOtherKeysOfTheSameProviderWithoutService() {
    UUID broken = UUID.randomUUID();
    UUID healthy = UUID.randomUUID();
    Supplier<String> down = () -> {
      throw new IllegalStateException("conexión rechazada");
    };

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> executor.run(spec(broken, down))).isInstanceOf(IllegalStateException.class);
    }
    assertThatThrownBy(() -> executor.run(spec(broken, () -> "no llega")))
        .isInstanceOf(ProviderUnavailableException.class);

    assertThat(executor.run(spec(healthy, () -> "responde"))).isEqualTo("responde");
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(Outcome.OK);
  }

  @Test
  void aVaultOutageIsRecordedAsTheKeyStoreAndDoesNotCountAgainstTheProvider() {
    UUID key = UUID.randomUUID();
    Supplier<String> vaultDown = () -> {
      throw new ProviderException("SECRET_STORE_UNAVAILABLE", "El almacén de claves no está disponible");
    };

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> executor.run(spec(key, vaultDown))).isInstanceOf(ProviderException.class);
    }

    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(Outcome.SECRET_STORE_UNAVAILABLE);
    assertThat(executor.run(spec(key, () -> "volvió el Vault"))).isEqualTo("volvió el Vault");
    assertThat(GatewayCallFailure.isSecretStoreUnavailable(new IllegalStateException(
        new ProviderException("SECRET_STORE_UNAVAILABLE", "x")))).isTrue();
    assertThat(GatewayCallFailure.isSecretStoreUnavailable(new ProviderException("PROVIDER_HTTP_500", "x")))
        .isFalse();
  }
}
