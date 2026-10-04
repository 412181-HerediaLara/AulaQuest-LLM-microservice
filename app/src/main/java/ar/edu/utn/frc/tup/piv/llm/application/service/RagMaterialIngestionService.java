package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Punto de entrada de la ingesta asíncrona de materiales del curso (HU 4477):
 * encola el trabajo y permite consultar su estado; el worker lo procesa. */
@Service
public class RagMaterialIngestionService {

  /** Cola interna de trabajos de ingesta. */
  private final RagIngestionJobRepository jobs;

  /** @param jobsParam cola interna de trabajos */
  public RagMaterialIngestionService(RagIngestionJobRepository jobsParam) {
    this.jobs = jobsParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @param source material a procesar (incluye su trazabilidad)
   * @return el trabajo encolado, o vacío si ese material ya tenía uno pendiente */
  public Optional<RagIngestionJob> enqueue(UUID courseCohortId, RagIngestionJob.Source source) {
    return jobs.enqueue(courseCohortId, source);
  }

  /** @param jobId trabajo a consultar
   * @return el trabajo, si existe */
  public Optional<RagIngestionJob> find(UUID jobId) {
    return jobs.findById(jobId);
  }
}
