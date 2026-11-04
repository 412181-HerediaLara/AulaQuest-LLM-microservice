package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentRetirementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialRetirementQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseRetirement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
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
  private final RagDocumentRetirementPort documents;
  /** Cola de ingesta, para descartar lo pendiente. */
  private final RagMaterialRetirementQueuePort jobs;
  /** Retiro auditado de cada versión. */
  private final RagVersionActivationService versions;
  /** Guardián de versión monotónica para descarte causal de retiros obsoletos. */
  private final RagMaterialVersionGuard guard;

  /** @param documentsParam repositorio de documentos RAG
   * @param jobsParam cola de ingesta
   * @param versionsParam retiro auditado de versiones */
  public RagMaterialRetirementService(
      RagDocumentRetirementPort documentsParam,
      RagMaterialRetirementQueuePort jobsParam,
      RagVersionActivationService versionsParam) {
    this(documentsParam, jobsParam, versionsParam, null);
  }

  /** @param documentsParam repositorio de documentos RAG
   * @param jobsParam cola de ingesta
   * @param versionsParam retiro auditado de versiones
   * @param versionGuardParam guardián de versión monotónica */
  @org.springframework.beans.factory.annotation.Autowired
  public RagMaterialRetirementService(
      RagDocumentRetirementPort documentsParam,
      RagMaterialRetirementQueuePort jobsParam,
      RagVersionActivationService versionsParam,
      @org.springframework.beans.factory.annotation.Autowired(required = false)
      RagMaterialVersionGuard versionGuardParam) {
    this.documents = documentsParam;
    this.jobs = jobsParam;
    this.versions = versionsParam;
    this.guard = versionGuardParam;
  }

  /** @return el guardián de versión monotónica */
  public RagMaterialVersionGuard versionGuard() {
    return guard != null ? guard : new RagMaterialVersionGuard(null);
  }

  /**
   * @param cohort cohorte propietaria
   * @param material material retirado
   * @param version versión declarada por Cursos
   * @param actor identidad y correlación
   * @param reason motivo auditado
   * @return versiones retiradas */
  @Transactional
  public int retireMaterial(UUID cohort, String material, int version,
      RagVersionAuditPort.Actor actor, String reason) {
    if (guard != null && guard.isRetirementOutdated(cohort, material, version)) {
      LOG.info("Retiro omitido para material {} versión {}: versión activa es superior", material, version);
      return 0;
    }
    jobs.recordRetirement(cohort, material, version);
    return retireMaterial(cohort, material, actor, reason);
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
    // Dedup de contenido (Fase 2/C3): se toma el candado del contenido (mismo
    // key
    // que el indexador) antes de decidir el retiro, para no correr contra una
    // dedup/activación concurrente. Los documentos compartidos por otro
    // material
    // activo no se retiran.
    documents.contentHashesForContent(courseCohortId, contentId)
        .forEach(hash -> documents.lockContentHash(courseCohortId, hash));
    List<RagDocument> own = documents.findRetireableByContent(courseCohortId, contentId);
    documents.removeLinksForContent(courseCohortId, contentId);
    int retired = versions.retireAll(own, courseCohortId, actor, reason);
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
    int retired =
        versions.retireAll(
            documents.findNotRetiredByCourse(courseCohortId), courseCohortId, actor, reason);
    documents.removeLinksForCourse(courseCohortId);
    LOG.info(
        "Material del curso retirado [cohorte={}, versiones={}, jobsDescartados={}]",
        courseCohortId,
        retired,
        cancelled);
    return new CourseRetirement(cancelled, retired);
  }
}
