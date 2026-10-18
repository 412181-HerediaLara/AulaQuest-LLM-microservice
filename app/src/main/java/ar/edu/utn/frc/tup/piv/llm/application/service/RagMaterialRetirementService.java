package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentRetirementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialRetirementQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseRetirement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.ArrayList;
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

  /** @param documentsParam repositorio de documentos RAG
   * @param jobsParam cola de ingesta
   * @param versionsParam retiro auditado de versiones */
  public RagMaterialRetirementService(
      RagDocumentRetirementPort documentsParam,
      RagMaterialRetirementQueuePort jobsParam,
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
    // Dedup de contenido (Fase 2): el material puede estar servido por un
    // documento que comparte con otro material_id. Se quitan sus enlaces y se
    // retira el documento solo si no le quedan enlaces activos.
    List<RagDocument> candidates =
        new ArrayList<>(documents.findNotRetiredByContent(courseCohortId, contentId));
    for (RagDocument linked : documents.findLinkedToContent(courseCohortId, contentId)) {
      if (candidates.stream().noneMatch(candidate -> candidate.id().equals(linked.id()))) {
        candidates.add(linked);
      }
    }
    documents.removeLinksForContent(courseCohortId, contentId);
    List<RagDocument> own =
        candidates.stream().filter(document -> documents.activeLinks(document.id()) == 0).toList();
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
