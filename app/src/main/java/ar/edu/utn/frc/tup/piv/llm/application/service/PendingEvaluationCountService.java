package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PendingEvaluationCountPort;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Conteo de intentos sin nota de un curso, para que el servicio de cursos
 * decida si puede cerrarlo (US #4996). Es una lectura: no bloquea nada ni
 * audita; el bloqueo y su registro los hace quien cierra el curso. */
@Service
public class PendingEvaluationCountService {
  /** Deja constancia de cada consulta. */
  private static final Logger LOG = LoggerFactory.getLogger(PendingEvaluationCountService.class);

  /** Conteo de intentos diferidos y pendientes de calibración, sin duplicados. */
  private final PendingEvaluationCountPort pending;

  /** @param pendingParam conteo de intentos sin nota */
  public PendingEvaluationCountService(PendingEvaluationCountPort pendingParam) {
    this.pending = pendingParam;
  }

  /** @param courseCohortId cohorte del curso consultado
   * @param caller servicio que consulta, con su usuario delegado si lo informó
   * @return cantidad de intentos sin nota y fecha del más antiguo */
  public PendingEvaluationCount countFor(UUID courseCohortId, CallerIdentity caller) {
    PendingEvaluationCount count = pending.countFor(courseCohortId);
    LOG.info(
        "Conteo de pendientes consultado [servicio={}, usuario={}, curso={}, pendientes={}]",
        caller.serviceId(),
        caller.delegatedUserId(),
        courseCohortId,
        count.pendingCount());
    return count;
  }
}
