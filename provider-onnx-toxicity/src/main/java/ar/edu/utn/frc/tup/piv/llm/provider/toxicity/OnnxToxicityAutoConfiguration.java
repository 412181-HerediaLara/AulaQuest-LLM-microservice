package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el proveedor de toxicidad ONNX como bean en el classpath. No carga
 * ningún modelo: el servicio vive aparte y solo se lo llama por HTTPS. */
@AutoConfiguration
public final class OnnxToxicityAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  OnnxToxicityAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  /** @param objectMapper serializador JSON de la aplicación
   * @return el adapter del proveedor */
  @Bean
  OnnxToxicityProviderAdapter onnxToxicityProviderAdapter(ObjectMapper objectMapper) {
    return new OnnxToxicityProviderAdapter(objectMapper);
  }
}
