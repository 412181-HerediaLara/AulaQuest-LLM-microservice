package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Vectoriza los bloques de un manual por lotes (AI Gateway) y anota el avance.
 * Un bloque largo se parte en tramos y su vector es el promedio normalizado.
 */
@Component
public class HelpManualEmbedder {

  /** Largo máximo de cada tramo que se vectoriza. */
  private static final int MAX_EMBEDDING_CHARS = 1500;

  /** Intentos por lote. */
  private static final int BATCH_ATTEMPTS = 2;

  /** Servicio de embeddings. */
  private final FixedModelEmbeddingService embeddingService;

  /** Repositorio de manuales, para anotar el avance. */
  private final HelpManualRepositoryPort manualRepository;

  /** Tramos por llamada. */
  private final int batchSize;

  /** Plazo por lote. */
  private final long embeddingTimeoutMs;

  /** Tope de bloques a vectorizar por manual. */
  private final int maxSegments;

  /**
   * @param embeddingServiceParam embeddings
   * @param manualRepositoryParam manuales
   * @param batchSizeParam tramos por llamada
   * @param embeddingTimeoutMsParam plazo por lote
   * @param maxSegmentsParam tope de bloques
   */
  public HelpManualEmbedder(
      FixedModelEmbeddingService embeddingServiceParam,
      HelpManualRepositoryPort manualRepositoryParam,
      @Value("${llm.help.manuals.embedding-batch-size:32}") int batchSizeParam,
      @Value("${llm.help.manuals.embedding-timeout-ms:15000}") long embeddingTimeoutMsParam,
      @Value("${llm.help.manuals.max-segments}") int maxSegmentsParam) {
    this.embeddingService = embeddingServiceParam;
    this.manualRepository = manualRepositoryParam;
    this.batchSize = batchSizeParam;
    this.embeddingTimeoutMs = embeddingTimeoutMsParam;
    this.maxSegments = maxSegmentsParam;
  }

  /**
   * Vectoriza los bloques; cada lote anota el avance del manual.
   *
   * @param manualId manual en indexación
   * @param userId usuario al que se atribuyen las llamadas
   * @param rawChunks bloques sin vector
   * @return los mismos bloques con su vector
   */
  public List<HelpManualChunk> embed(UUID manualId, UUID userId, List<HelpManualChunk> rawChunks) {
    List<String> segments = new ArrayList<>();
    List<Integer> owners = new ArrayList<>();
    for (int i = 0; i < rawChunks.size(); i++) {
      for (String segment : segments(rawChunks.get(i))) {
        segments.add(segment);
        owners.add(i);
      }
    }
    if (segments.size() > maxSegments) {
      throw new HelpPdfValidationException(
          "El manual supera el máximo de " + maxSegments + " bloques a indexar (tiene " + segments.size() + ")");
    }
    List<float[]> vectors = new ArrayList<>(segments.size());
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.PLATFORM, null, userId);
    for (int from = 0; from < segments.size(); from += batchSize) {
      List<String> batch = segments.subList(from, Math.min(segments.size(), from + batchSize));
      AiCallScope.with(attribution, () -> embedBatch(batch)).forEach(result -> vectors.add(result.vector()));
      manualRepository.touchProgress(manualId, Instant.now());
    }
    return withVectors(rawChunks, owners, vectors);
  }

  private List<EmbeddingResult> embedBatch(List<String> batch) {
    AtomicReference<RuntimeException> error = new AtomicReference<>();
    for (int attempt = 0; attempt < BATCH_ATTEMPTS; attempt++) {
      Optional<List<EmbeddingResult>> results = tryBatch(batch, error);
      if (results.isPresent()) {
        return results.get();
      }
    }
    throw error.get();
  }

  // Un intento: devuelve los vectores, o vacío y deja anotado el error.
  private Optional<List<EmbeddingResult>> tryBatch(
      List<String> batch, AtomicReference<RuntimeException> error) {
    try {
      List<EmbeddingResult> results = embeddingService.embedBatch(batch, Duration.ofMillis(embeddingTimeoutMs));
      if (results != null && results.size() == batch.size()) {
        if (results.stream().allMatch(HelpManualEmbedder::hasVector)) {
          return Optional.of(results);
        }
        error.set(new IllegalStateException("El proveedor devolvió un bloque sin vector"));
      } else {
        error.set(new IllegalStateException("El proveedor devolvió menos embeddings de los pedidos"));
      }
    } catch (RuntimeException e) {
      error.set(e);
    }
    return Optional.empty();
  }

  private static boolean hasVector(EmbeddingResult result) {
    return result != null && result.vector() != null && result.vector().length > 0;
  }

  // Cada bloque recibe el promedio normalizado de los vectores de sus tramos.
  private List<HelpManualChunk> withVectors(
      List<HelpManualChunk> rawChunks, List<Integer> owners, List<float[]> vectors) {
    List<float[]> sums = new ArrayList<>(rawChunks.size());
    rawChunks.forEach(chunk -> sums.add(new float[0]));
    for (int i = 0; i < vectors.size(); i++) {
      sums.set(owners.get(i), add(sums.get(owners.get(i)), vectors.get(i)));
    }
    List<HelpManualChunk> embedded = new ArrayList<>(rawChunks.size());
    for (int i = 0; i < rawChunks.size(); i++) {
      float[] sum = sums.get(i);
      embedded.add(rawChunks.get(i).withEmbedding(sum.length == 0 ? (float[]) null : normalize(sum)));
    }
    return embedded;
  }

  private float[] add(float[] total, float... vector) {
    if (vector == null) {
      return total;
    }
    float[] out = total.length == 0 ? new float[vector.length] : total;
    for (int i = 0; i < out.length && i < vector.length; i++) {
      out[i] += vector[i];
    }
    return out;
  }

  private float[] normalize(float... sum) {
    double norm = 0;
    for (float v : sum) {
      norm += (double) v * v;
    }
    if (norm == 0) {
      return sum;
    }
    float scale = (float) (1 / Math.sqrt(norm));
    float[] out = new float[sum.length];
    for (int i = 0; i < sum.length; i++) {
      out[i] = sum[i] * scale;
    }
    return out;
  }

  // Textos a vectorizar: contexto (grupo y título) + apartado, en tramos.
  private List<String> segments(HelpManualChunk chunk) {
    HelpSectionRef ref = chunk.section();
    String prefix = ref.groupTitle() + " - " + ref.featureTitle() + "\n" + ref.blockType().label() + "\n";
    String content = chunk.content();
    int room = Math.max(1, MAX_EMBEDDING_CHARS - prefix.length());
    List<String> segments = new ArrayList<>();
    for (int from = 0; from < content.length() || segments.isEmpty(); from += room) {
      segments.add(prefix + content.substring(from, Math.min(content.length(), from + room)));
    }
    return segments;
  }
}
