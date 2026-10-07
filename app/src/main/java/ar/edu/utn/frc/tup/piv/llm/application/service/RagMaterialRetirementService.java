package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseRetirement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Retiro de material decidido fuera del docente (#3983): descarta los
 * trabajos pendientes y retira cada versión no retirada por el mismo camino
 * que el endpoint, así quedan {@code retired_at}, la auditoría y la caché
 * invalidada. */
@Service
public class RagMaterialRetirementService {
  /** Traza de los retiros de material. */
  private static final Logger LOG = LoggerFactory.getLogger(RagMaterialRetirementService.class);

  /** Versiones del material a retirar. */
  private final RagDocumentRepository documents;
  /** Cola de ingesta, para descartar lo pendiente. */
  private final RagIngestionJobRepository jobs;
  /** Retiro auditado de cada versión. */
  private final RagVersionActivationService versions;

  /** @param documentsParam repositorio de documentos RAG
   * @param jobsParam cola de ingesta
   * @param versionsParam retiro auditado de versiones */
  public RagMaterialRetirementService(
      RagDocumentRepository documentsParam,
      RagIngestionJobRepository jobsParam,
      RagVersionActivationService versionsParam) {
    this.documents = documentsParam;
    this.jobs = jobsParam;
    this.versions = versionsParam;
  }

  /** Descarta los trabajos abiertos (volverían a indexarlo) y retira todo.
   * @param courseCohortId cohorte propietaria
   * @param contentId material en Tema 02
   * @param actor quién origina el retiro (correlación del evento)
   * @param reason motivo auditado
   * @return cantidad de versiones retiradas */
  @Transactional
  public int retireMaterial(
      UUID courseCohortId, String contentId, RagVersionAuditPort.Actor actor, String reason) {
    int cancelled = jobs.cancelOpenFor(courseCohortId, contentId);
    int retired = 0;
    for (RagDocument version : documents.findNotRetiredByContent(courseCohortId, contentId)) {
      versions.retire(version.id(), courseCohortId, actor, reason);
      retired++;
    }
    LOG.info(
        "Material retirado [contentId={}, versiones={}, jobsDescartados={}]",
        contentId,
        retired,
        cancelled);
    return retired;
  }

  /** Retira todo el material de un curso (#3985): descarta sus trabajos
   * abiertos y retira cada versión no retirada, conservando la auditoría.
   * @param courseCohortId cohorte cuyo material se retira
   * @param actor quién origina el retiro
   * @param reason motivo auditado
   * @return cuántos trabajos se descartaron y cuántas versiones se retiraron */
  @Transactional
  public CourseRetirement retireCourse(
      UUID courseCohortId, RagVersionAuditPort.Actor actor, String reason) {
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }
    int cancelled = jobs.cancelOpenForCourse(courseCohortId);
    int retired = 0;
    for (RagDocument version : documents.findNotRetiredByCourse(courseCohortId)) {
      versions.retire(version.id(), courseCohortId, actor, reason);
      retired++;
    }
    LOG.info(
        "Material del curso retirado [cohorte={}, versiones={}, jobsDescartados={}]",
        courseCohortId,
        retired,
        cancelled);
    return new CourseRetirement(cancelled, retired);
  }
}
