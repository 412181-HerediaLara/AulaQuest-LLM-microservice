package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionJobQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Consulta y reintento de trabajos de ingesta asíncrona para la interfaz
 * docente (HU #4008). Expone la cola al adaptador web sin que este dependa
 * directamente del adaptador de persistencia (ADR-003). */
@Service
public class RagIngestionJobService {

  /** Causa registrada por la recuperación de un worker interrumpido. */
  public static final String WORKER_INTERRUPTED = "WORKER_INTERRUPTED";

  /** Cola interna de ingesta sobre PostgreSQL. */
  private final RagIngestionJobQueryPort repository;

  /** @param repositoryParam cola interna de ingesta */
  public RagIngestionJobService(RagIngestionJobQueryPort repositoryParam) {
    this.repository = repositoryParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @return los trabajos de ingesta de la cohorte, más recientes primero */
  public List<RagIngestionJob> findByCourseCohortId(UUID courseCohortId) {
    return repository.findByCourseCohortId(courseCohortId);
  }

  /** @param id identificador del trabajo
   * @return el trabajo, si existe */
  public Optional<RagIngestionJob> findById(UUID id) {
    return repository.findById(id);
  }

  /** @param id trabajo en estado FAILED a reintentar
   * @return {@code true} si estaba en FAILED y se reencoló */
  public boolean retryFailed(UUID id) {
    return repository.retryFailed(id);
  }

  /** Un trabajo es reintentable si falló de forma recuperable o si quedó en
   * Dead-Letter por una interrupción del worker (fallo de plataforma, no del
   * material), y conserva una URL (o el texto inline de una sección) para
   * reanudar. El reintento siempre es explícito: nunca es automático.
   * @param job trabajo a evaluar
   * @return {@code true} si el endpoint de reintento debe aceptarlo */
  public static boolean canRetry(RagIngestionJob job) {
    // Una sección no tiene URL: su texto inline es lo que permite reanudarla.
    if (job.url() == null && !job.hasSectionContent()) {
      return false;
    }
    return job.state() == RagJobState.FAILED
        || (job.state() == RagJobState.DEAD_LETTER
            && WORKER_INTERRUPTED.equals(job.lastError()));
  }
}
