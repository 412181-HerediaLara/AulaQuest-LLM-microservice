package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Vectoriza con un modelo fijo (ej. el ONNX local del servidor), sin
 * resolver la asignación de embedding de ninguna organización. Sigue
 * pasando por el AI Gateway: uso, reintentos y plazo.
 */
@Service
public class FixedModelEmbeddingService {

  /** Dimensiones esperadas del vector. */
  private static final int EXPECTED_DIMENSIONS = 768;

  /** Adaptador de vectorización. */
  private final EmbeddingPort adapter;

  /** Decorador del AI Gateway. */
  private final GatewayExecutor executor;

  /** Proveedor del modelo (el ONNX local del servidor). */
  private final String provider;

  /** Modelo de embeddings. */
  private final String modelId;

  /**
   * @param adapterParam adaptador local, sin despliegue ni credencial
   * @param executorParam decorador del AI Gateway
   * @param providerParam proveedor del modelo
   * @param modelIdParam modelo de embeddings
   */
  @Autowired
  public FixedModelEmbeddingService(
      @Qualifier("localOnnxEmbeddingPort") EmbeddingPort adapterParam,
      GatewayExecutor executorParam,
      @Value("${llm.help.embedding.provider}") String providerParam,
      @Value("${llm.provider.onnx-local.model-id}") String modelIdParam) {
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.provider = providerParam;
    this.modelId = modelIdParam;
  }

  /**
   * @param adapterParam adaptador (sin reintentos ni presupuesto)
   * @param providerParam proveedor del modelo
   * @param modelIdParam modelo de embeddings
   */
  public FixedModelEmbeddingService(
      EmbeddingPort adapterParam, String providerParam, String modelIdParam) {
    this(adapterParam, GatewayExecutor.disabled(), providerParam, modelIdParam);
  }

  /**
   * @param text texto a vectorizar
   * @param timeout plazo de cada intento
   * @return resultado con el vector ya validado
   */
  public EmbeddingResult embedQuery(String text, Duration timeout) {
    var config = model();
    return run(config, GatewayUsageLog.estimateTokens(text), timeout,
        () -> adapter.embedQuery(config, text), this::validate);
  }

  /**
   * @param texts textos a vectorizar
   * @param timeout plazo de cada intento
   * @return un resultado por texto, en el mismo orden
   */
  public List<EmbeddingResult> embedBatch(List<String> texts, Duration timeout) {
    if (texts == null || texts.isEmpty()) {
      return List.of();
    }
    var config = model();
    int tokens = texts.stream().mapToInt(GatewayUsageLog::estimateTokens).sum();
    return run(config, tokens, timeout, () -> adapter.embedDocuments(config, texts), this::validateBatch);
  }

  // Despliegue sintético: no está en la base ni pertenece a ninguna organización.
  private ModelDeploymentSummary model() {
    UUID id = UUID.nameUUIDFromBytes((provider + ":" + modelId).getBytes(StandardCharsets.UTF_8));
    return new ModelDeploymentSummary(id, provider, modelId, null, "ENABLED");
  }

  private <T> T run(
      ModelDeploymentSummary config,
      int tokens,
      Duration timeout,
      java.util.function.Supplier<T> call,
      java.util.function.Consumer<T> validator) {
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.EMBEDDING, config.provider(), config.modelId(), null),
        new GatewayExecutor.Execution<>(
            tokens, timeout, new GatewayExecutor.Callbacks<>(call, result -> null, validator)),
        new GatewayExecutor.FailurePolicy(
            "El adaptador de embeddings superó el timeout de " + timeout.toMillis() + "ms",
            "Fallo al invocar el adaptador de embeddings",
            EmbeddingTimeoutException::new,
            true),
        AiCallScope.current());
    return executor.run(spec, null);
  }

  private void validate(EmbeddingResult result) {
    if (result == null || result.vector() == null) {
      throw new InvalidEmbeddingException("El adaptador de embeddings devolvió un vector vacío");
    }
    requireValid(result);
  }

  // Un bloque sin vector quedaría fuera de la búsqueda semántica: falla el lote.
  private void validateBatch(List<EmbeddingResult> batch) {
    if (batch == null) {
      throw new InvalidEmbeddingException("El adaptador de embeddings devolvió un lote nulo");
    }
    for (EmbeddingResult result : batch) {
      if (result == null || result.vector() == null || result.vector().length == 0) {
        throw new InvalidEmbeddingException("El lote trae un bloque sin vector");
      }
      requireValid(result);
    }
  }

  private static void requireValid(EmbeddingResult result) {
    float[] vector = result.vector();
    if (vector.length != EXPECTED_DIMENSIONS) {
      throw new InvalidEmbeddingException(
          "El vector tiene " + vector.length + " dimensiones, se esperaban " + EXPECTED_DIMENSIONS);
    }
    for (float value : vector) {
      if (!Float.isFinite(value)) {
        throw new InvalidEmbeddingException("El vector contiene componentes no finitos (NaN o infinito)");
      }
    }
  }
}
