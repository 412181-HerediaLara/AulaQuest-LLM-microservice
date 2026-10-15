package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/** Registra el proveedor ONNX local solo si se habilita explícitamente: carga
 * el modelo en memoria al arrancar, así que sin archivos configurados no debe
 * existir. */
@AutoConfiguration
@ConditionalOnProperty(prefix = "llm.provider.onnx-local", name = "enabled", havingValue = "true")
public final class OnnxLocalAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  OnnxLocalAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  /** @param modelPath ruta al archivo {@code .onnx}
   * @param tokenizerPath ruta al {@code tokenizer.json}
   * @param threads hilos máximos de ONNX Runtime por inferencia; 0, sin tope
   * @return el modelo ya cargado en memoria */
  @Bean
  TextEmbedder onnxTextEmbedder(
      @Value("${llm.provider.onnx-local.model-path:}") String modelPath,
      @Value("${llm.provider.onnx-local.tokenizer-path:}") String tokenizerPath,
      @Value("${llm.provider.onnx-local.threads:0}") int threads) {
    return new OnnxTextEmbedder(path(modelPath), path(tokenizerPath), threads);
  }

  /** @param modelId identificador del modelo para el deployment
   * @param queryPrefix prefijo de consulta (e5: {@code query:})
   * @param documentPrefix prefijo de documento (e5: {@code passage:})
   * @param embedder modelo ya cargado
   * @return el adapter del proveedor local */
  @Bean
  OnnxLocalProviderAdapter onnxLocalProviderAdapter(
      @Value("${llm.provider.onnx-local.model-id:multilingual-e5-base}") String modelId,
      @Value("${llm.provider.onnx-local.query-prefix:query:}") String queryPrefix,
      @Value("${llm.provider.onnx-local.document-prefix:passage:}") String documentPrefix,
      TextEmbedder embedder) {
    return new OnnxLocalProviderAdapter(
        new OnnxLocalSettings(modelId, queryPrefix, documentPrefix), embedder);
  }

  private static Path path(String raw) {
    return raw == null || raw.isBlank() ? null : Path.of(raw);
  }
}
