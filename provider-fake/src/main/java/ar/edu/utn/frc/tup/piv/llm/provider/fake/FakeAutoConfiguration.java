package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el adapter fake como bean en el classpath. */
@AutoConfiguration
public final class FakeAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  FakeAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  /** @param objectMapper serializador para el JSON de puntajes del evaluador.
   * @return el adapter fake, listo para registrarse en {@code ProviderRegistry}. */
  @Bean
  FakeProviderAdapter fakeProviderAdapter(ObjectMapper objectMapper) {
    return new FakeProviderAdapter(objectMapper);
  }
}
