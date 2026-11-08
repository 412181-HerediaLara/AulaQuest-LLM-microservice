package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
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

  /** Tope de segmentos a vectorizar por manual. */
  static final int MAX_SEGMENTS = 5000;

  /** Servicio de embeddings. */
  private final EmbeddingInvocationService embeddingService;

  /** Repositorio de manuales, para anotar el avance. */
  private final HelpManualRepositoryPort manualRepository;

  /** Tramos por llamada. */
  private final int batchSize;

  /** Plazo por lote. */
  private final long embeddingTimeoutMs;

  /** Contexto donde se fija la organización de la tarea de indexación. */
  private final OrganizationScopeContext organizations;

  /** Organización dueña de la configuración de embeddings de los manuales de plataforma. */
  private final String embeddingOrganizationId;

  /**
   * @param embeddingServiceParam servicio de embeddings
   * @param manualRepositoryParam repositorio de manuales
   * @param batchSizeParam tramos por llamada
   * @param embeddingTimeoutMsParam plazo por lote
   * @param organizationsParam contexto de organización
   * @param embeddingOrganizationIdParam organización cuya configuración de embeddings usan los manuales
   */
  public HelpManualEmbedder(
      EmbeddingInvocationService embeddingServiceParam,
      HelpManualRepositoryPort manualRepositoryParam,
      @Value("${llm.help.manuals.embedding-batch-size:32}") int batchSizeParam,
      @Value("${llm.help.manuals.embedding-timeout-ms:15000}") long embeddingTimeoutMsParam,
      OrganizationScopeContext organizationsParam,
      @Value("${llm.help.manuals.embedding-organization-id:}") String embeddingOrganizationIdParam) {
    this.embeddingService = embeddingServiceParam;
    this.manualRepository = manualRepositoryParam;
    this.batchSize = batchSizeParam;
    this.embeddingTimeoutMs = embeddingTimeoutMsParam;
    this.organizations = organizationsParam;
    this.embeddingOrganizationId = embeddingOrganizationIdParam;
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
    if (segments.size() > MAX_SEGMENTS) {
      throw new HelpPdfValidationException(
          "El manual supera el máximo de " + MAX_SEGMENTS + " bloques a indexar (tiene " + segments.size() + ")");
    }
    List<float[]> vectors = new ArrayList<>(segments.size());
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.PLATFORM, null, userId);
    // Un manual de plataforma no tiene organización: el modelo sale de la configurada para ayuda.
    try (var ignored = organizations.bindOrganization(configuredOrganization())) {
      for (int from = 0; from < segments.size(); from += batchSize) {
        List<String> batch = segments.subList(from, Math.min(segments.size(), from + batchSize));
        AiCallScope.with(attribution, () -> embedBatch(batch)).forEach(result -> vectors.add(result.vector()));
        manualRepository.touchProgress(manualId, Instant.now());
      }
    }
    return withVectors(rawChunks, owners, vectors);
  }

  private UUID configuredOrganization() {
    try {
      return UUID.fromString(embeddingOrganizationId.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException(
          "Falta configurar llm.help.manuals.embedding-organization-id (UUID de la organización"
              + " dueña del modelo de embeddings de los manuales)", e);
    }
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
        return Optional.of(results);
      }
      error.set(new IllegalStateException("El proveedor devolvió menos embeddings de los pedidos"));
    } catch (RuntimeException e) {
      error.set(e);
    }
    return Optional.empty();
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
