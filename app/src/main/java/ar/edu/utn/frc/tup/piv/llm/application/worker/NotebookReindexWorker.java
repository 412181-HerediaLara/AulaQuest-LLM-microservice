package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookReindexPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Vuelve a vectorizar las fuentes propias que quedaron con el vector de otro
 * modelo de embeddings que el activo en su cohorte: mientras tanto la búsqueda las
 * excluye. Es institucional (no cobra al alumno) y reutiliza el texto ya guardado.
 * Si falla, posterga la fuente con una espera que crece hasta un tope. */
@Component
@ConditionalOnProperty(prefix = "llm.agent.notebook", name = "enabled", havingValue = "true")
public class NotebookReindexWorker {
  /** Registro de diagnóstico; nunca incluye contenido del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookReindexWorker.class);
  /** Cuánto vale el reclamo, y espera antes de reintentar una fuente que falló. */
  private static final Duration LEASE = Duration.ofMinutes(5);
  /** Plazo de vectorizar todos los fragmentos de una fuente. */
  private static final Duration EMBEDDING_TIMEOUT = Duration.ofMinutes(2);
  /** Fallos seguidos tras los que la fuente espera {@link #EXHAUSTED_WAIT}. */
  static final int MAX_ATTEMPTS = 5;
  /** Espera de una fuente que agotó sus intentos. */
  static final Duration EXHAUSTED_WAIT = Duration.ofHours(24);
  /** Fuentes con fallos que se recuerdan a la vez; al pasarlo se olvidan todas. */
  static final int MAX_TRACKED = 10_000;

  /** Fallos seguidos por fuente en esta instancia; se olvida al reindexarla. */
  private final Map<UUID, Integer> failures = new ConcurrentHashMap<>();

  /** Cola de fuentes por reindexar. */
  private final NotebookReindexPort queue;
  /** Vectorización con el modelo de la cohorte. */
  private final EmbeddingInvocationService embeddings;
  /** Organización de la fila que se procesa. */
  private final OrganizationScopeContext organizations;

  /** @param queueParam cola de fuentes por reindexar
   * @param embeddingsParam vectorización
   * @param organizationsParam organización de la fila */
  public NotebookReindexWorker(NotebookReindexPort queueParam, EmbeddingInvocationService embeddingsParam,
      OrganizationScopeContext organizationsParam) {
    this.queue = queueParam;
    this.embeddings = embeddingsParam;
    this.organizations = organizationsParam;
  }

  /** Reindexa una fuente por vuelta. */
  @Scheduled(fixedDelayString = "${llm.agent.notebook.reindex-delay-ms:30000}")
  public void poll() {
    try {
      processNext();
    } catch (RuntimeException unexpected) {
      LOG.warn("Cuaderno: falló una vuelta del reindexado [motivo={}]", unexpected.getClass().getSimpleName());
    }
  }

  /** @return si había una fuente para reindexar */
  public boolean processNext() {
    var claimed = queue.claimStale(LEASE);
    if (claimed.isEmpty()) {
      return false;
    }
    var stale = claimed.get();
    try (var ignored = organizations.bindOrganization(stale.organizationId())) {
      var attribution = new AiCallAttribution(AiCallDomain.RAG, stale.courseCohortId(), null);
      List<EmbeddingResult> vectors = AiCallScope.with(attribution,
          () -> embeddings.embedBatch(stale.contents(), EMBEDDING_TIMEOUT, attribution));
      if (vectors.size() != stale.contents().size()) {
        throw new IllegalStateException("El lote de embeddings no trae un vector por fragmento");
      }
      String model = vectors.isEmpty() ? null : vectors.get(0).model();
      if (queue.replaceVectors(stale.sourceId(), stale.token(),
          vectors.stream().map(EmbeddingResult::vector).toList(), model)) {
        failures.remove(stale.sourceId());
      } else {
        // Cambió o se borró: su historial de fallos ya no aplica.
        failures.remove(stale.sourceId());
        LOG.info("Cuaderno: la fuente {} cambió mientras se reindexaba", stale.sourceId());
      }
    } catch (RuntimeException failure) {
      if (failures.size() >= MAX_TRACKED && !failures.containsKey(stale.sourceId())) {
        failures.clear();
      }
      int attempt = failures.merge(stale.sourceId(), 1, Integer::sum);
      Duration wait = waitAfter(attempt);
      queue.postpone(stale.sourceId(), stale.token(), wait);
      LOG.warn("Cuaderno: no se pudo reindexar una fuente [sourceId={}, intento={}, espera={}, motivo={}]",
          stale.sourceId(), attempt, wait, failure.getClass().getSimpleName());
    }
    return true;
  }

  /** @param attempt fallos seguidos de la fuente, desde 1
   * @return el lease duplicado por cada fallo, o un día al agotar los intentos */
  static Duration waitAfter(int attempt) {
    if (attempt >= MAX_ATTEMPTS) {
      return EXHAUSTED_WAIT;
    }
    return LEASE.multipliedBy(1L << (attempt - 1));
  }
}
