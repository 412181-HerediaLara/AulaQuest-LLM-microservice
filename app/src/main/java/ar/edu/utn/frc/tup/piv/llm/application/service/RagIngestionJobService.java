package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Consulta y reintento de trabajos de ingesta asíncrona para la interfaz
 * docente (HU #4008). Expone la cola al adaptador web sin que este dependa
 * directamente del adaptador de persistencia (ADR-003). */
@Service
public class RagIngestionJobService {

  /** Cola interna de ingesta sobre PostgreSQL. */
  private final RagIngestionJobRepository repository;

  /** @param repositoryParam cola interna de ingesta */
  public RagIngestionJobService(RagIngestionJobRepository repositoryParam) {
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
}
