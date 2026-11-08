package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.EmbeddedChunk;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.PendingChunk;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Reindexado de fragmentos RAG (LLM-EP09-H03, #3948): completa los que
 * quedaron pendientes de embedding (#3947) y reembebe los de otro modelo
 * (ADR-023, plan de reindexado). Cada lote se toma, vectoriza y guarda en una
 * fases cortas de claim y cierre; nunca mantiene transacciones durante embeddings. */
@Service
public class RagReindexService {
  /** Margen conservador del lease respecto del plazo de la invocación. */
  private static final long LEASE_TIMEOUT_MULTIPLIER = 3;
  /** Margen de preparación/cierre de cada lote. */
  private static final Duration LEASE_MARGIN = Duration.ofSeconds(10);
  /** Piso de vigencia para lotes rápidos. */
  private static final Duration MINIMUM_LEASE = Duration.ofSeconds(30);
  /** Registro del avance (sin contenido de los fragmentos). */
  private static final Logger LOG = LoggerFactory.getLogger(RagReindexService.class);

  /** Ventana de exclusión de cohortes sin IA en memoria (FR-024). */
  private static final Duration NON_AI_COHORT_TTL = Duration.ofSeconds(60);

  /** Cola de reindexado. */
  private final RagReindexStore store;
  /** Vectorización por el AI Gateway (timeout, reintentos, breaker, uso). */
  private final EmbeddingInvocationService embeddings;
  /** Fragmentos por lote. */
  private final int batchSize;
  /** Timeout de cada llamada de embeddings. */
  private final Duration timeout;
  /** Guarda de acceso a modelos por cohorte. */
  private final CourseAiGuard guard;
  /** Reloj inyectable para vencimiento de exclusión en memoria. */
  private final Clock clock;
  /** Organización de cada curso mientras se vectoriza. */
  private final RowOrganizationScope rows;
  /** Cohortes sin IA detectadas recientemente y su instante de vencimiento. */
  private final ConcurrentMap<UUID, Instant> nonAiCohorts = new ConcurrentHashMap<>();

  /** Constructor de compatibilidad sin guarda ni reloj explícitos.
   * @param storeParam cola de reindexado
   * @param embeddingsParam vectorización por el AI Gateway
   * @param batchSizeParam fragmentos por lote
   * @param timeoutMs timeout de cada llamada de embeddings, en milisegundos */
  public RagReindexService(
      RagReindexStore storeParam,
      EmbeddingInvocationService embeddingsParam,
      int batchSizeParam,
      long timeoutMs) {
    this(storeParam, embeddingsParam, batchSizeParam, timeoutMs, null, Clock.systemUTC());
  }

  /** Constructor de compatibilidad con guarda pero sin reloj explícito.
   * @param storeParam cola de reindexado
   * @param embeddingsParam vectorización por el AI Gateway
   * @param batchSizeParam fragmentos por lote
   * @param timeoutMs timeout de cada llamada de embeddings, en milisegundos
   * @param guardParam guarda de acceso a modelos por cohorte */
  public RagReindexService(
      RagReindexStore storeParam,
      EmbeddingInvocationService embeddingsParam,
      int batchSizeParam,
      long timeoutMs,
      CourseAiGuard guardParam) {
    this(storeParam, embeddingsParam, batchSizeParam, timeoutMs, guardParam, Clock.systemUTC());
  }

  /** @param storeParam cola (fixtures, sin organización por curso)
   * @param embeddingsParam embeddings
   * @param batchSizeParam lote
   * @param timeoutMs timeout
   * @param guardParam guarda
   * @param clockParam reloj */
  public RagReindexService(
      RagReindexStore storeParam,
      EmbeddingInvocationService embeddingsParam,
      int batchSizeParam,
      long timeoutMs,
      CourseAiGuard guardParam,
      Clock clockParam) {
    this(storeParam, embeddingsParam, new Settings(batchSizeParam, timeoutMs, clockParam), guardParam, null);
  }

  /** @param storeParam cola
   * @param embeddingsParam embeddings
   * @param batchSizeParam lote
   * @param timeoutMs timeout
   * @param guardParam guarda
   * @param rowsParam organización de cada curso mientras se vectoriza */
  @Autowired
  public RagReindexService(
      RagReindexStore storeParam,
      EmbeddingInvocationService embeddingsParam,
      @Value("${llm.rag.reindex.batch-size:32}") int batchSizeParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long timeoutMs,
      CourseAiGuard guardParam,
      RowOrganizationScope rowsParam) {
    this(storeParam, embeddingsParam, new Settings(batchSizeParam, timeoutMs, Clock.systemUTC()), guardParam,
        rowsParam);
  }

  private RagReindexService(RagReindexStore storeParam, EmbeddingInvocationService embeddingsParam,
      Settings settings, CourseAiGuard guardParam, RowOrganizationScope rowsParam) {
    this.store = storeParam;
    this.embeddings = embeddingsParam;
    this.batchSize = settings.batchSize();
    this.timeout = Duration.ofMillis(settings.timeoutMs());
    this.guard = guardParam;
    this.clock = settings.clock() != null ? settings.clock() : Clock.systemUTC();
    this.rows = rowsParam;
  }

  /** @param batchSize fragmentos por lote
   * @param timeoutMs timeout de embeddings
   * @param clock reloj del TTL de cohortes sin IA */
  private record Settings(int batchSize, long timeoutMs, Clock clock) { }

  /** Procesa un lote de reindexado excluyendo cohortes sin IA.
   * @return fragmentos actualizados en este lote */
  public int reindexNextBatch() {
    Instant now = clock.instant();
    nonAiCohorts.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
    Set<UUID> excluded = new HashSet<>(nonAiCohorts.keySet());
    List<PendingChunk> batch = excluded.isEmpty()
        ? store.claimBatch(batchSize)
        : store.claimBatch(batchSize, excluded);
    if (batch.isEmpty()) {
      return 0;
    }
    try {
      return process(batch, now);
    } finally {
      store.release(batch);
    }
  }

  private int process(List<PendingChunk> batch, Instant now) {
    // ADR-027: cada curso puede tener su modelo de embeddings; se vectoriza por
    // curso.
    Map<UUID, List<PendingChunk>> byCourse = new LinkedHashMap<>();
    batch.forEach(chunk -> byCourse.computeIfAbsent(chunk.courseCohortId(), k -> new ArrayList<>()).add(chunk));
    Duration perCourse = timeout.multipliedBy(LEASE_TIMEOUT_MULTIPLIER).plus(LEASE_MARGIN);
    Duration lease = perCourse.compareTo(MINIMUM_LEASE) < 0 ? MINIMUM_LEASE : perCourse;
    // Los cursos se vectorizan uno detrás de otro: el claim del lote tiene que
    // cubrir a todos hasta que les toque su renovación propia.
    store.renew(batch, lease.multipliedBy(byCourse.size()));
    int updated = 0;
    for (Map.Entry<UUID, List<PendingChunk>> entry : byCourse.entrySet()) {
      UUID course = entry.getKey();
      List<PendingChunk> chunks = entry.getValue();
      if (course != null && guard != null && !guard.allowsRag(course)) {
        nonAiCohorts.put(course, now.plus(NON_AI_COHORT_TTL));
        LOG.debug("Reindexado RAG: cohorte sin IA excluida temporalmente [cohorte={}]", course);
        continue;
      }
      if (!store.renew(chunks, lease)) {
        continue;
      }
      try {
        // Se guarda por curso, mientras su claim sigue vigente.
        updated += updateInItsOrganization(course, chunks);
      } catch (CourseAiDisabledException | OrganizationScopeUnavailableException e) {
        if (course != null) {
          nonAiCohorts.put(course, now.plus(NON_AI_COHORT_TTL));
        }
        LOG.debug("Reindexado RAG: cohorte sin IA interceptada [cohorte={}]", course);
      }
    }
    LOG.info("Reindexado RAG [lote={}, actualizados={}]", batch.size(), updated);
    return updated;
  }

  // El modelo de embeddings es el de la organización del curso.
  private int updateInItsOrganization(UUID course, List<PendingChunk> chunks) {
    if (course == null || rows == null) {
      return store.update(embed(course, chunks));
    }
    return rows.call(null, course, () -> store.update(embed(course, chunks)));
  }

  private List<EmbeddedChunk> embed(UUID course, List<PendingChunk> chunks) {
    List<EmbeddingResult> results =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.RAG, course, null),
            () -> embeddings.embedBatch(chunks.stream().map(PendingChunk::content).toList(), timeout));
    List<EmbeddedChunk> embedded = new ArrayList<>(chunks.size());
    for (int i = 0; i < chunks.size() && i < results.size(); i++) {
      EmbeddingResult result = results.get(i);
      if (result != null && result.vector() != null && result.vector().length > 0) {
        embedded.add(new EmbeddedChunk(chunks.get(i).id(), result.vector(), result.modelKey(), chunks.get(i)));
      }
    }
    return embedded;
  }

  /** @param documentIds documentos a consultar
   * @return fragmentos pendientes de reindexar por documento */
  public Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds) {
    return store.pendingByDocument(documentIds);
  }
}
