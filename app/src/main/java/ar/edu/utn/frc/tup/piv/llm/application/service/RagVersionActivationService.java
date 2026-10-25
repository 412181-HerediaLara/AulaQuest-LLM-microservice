package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordina el ciclo de vida de las versiones (HU #4008): activación atómica
 * y retiro, purgando la caché de la cohorte (Tarea #4664) y auditando cada
 * transición en la misma transacción (#3986). El switch y sus validaciones
 * viven en {@link RagVersionActivationPort#activate}.
 *
 * <p>La purga por cohorte es refuerzo: la garantía la da el docKey. */
@Service
public class RagVersionActivationService {
  /** Motivo auditado de una activación pedida por un docente. */
  public static final String ACTIVATED_BY_TEACHER = "Activada por el docente";
  /** Motivo auditado de un retiro pedido por un docente. */
  public static final String RETIRED_BY_TEACHER = "Retirada por el docente";
  /** Traza de activaciones y retiros de versiones. */
  private static final Logger LOG = LoggerFactory.getLogger(RagVersionActivationService.class);

  /** Repositorio de documentos RAG, dueño del switch atómico. */
  private final RagVersionActivationPort documents;
  /** Caché de respuestas a invalidar tras cada cambio de versión. */
  private final RagQueryGuardrail guardrail;
  /** Auditoría de transiciones de versión (#3986), o {@code null} sin ella. */
  private final RagVersionAuditPort audit;

  /** Métricas de detalle del material; o {@code null}. */
  private final RagMetrics metrics;

  /** @param documentsParam repositorio de documentos RAG
   * @param guardrailParam guardarraíl con la caché de respuestas por cohorte
   * @param auditParam auditoría de transiciones de versión
   * @param metricsParam métricas de detalle del material */
  @Autowired
  public RagVersionActivationService(
      RagVersionActivationPort documentsParam,
      RagQueryGuardrail guardrailParam,
      RagVersionAuditPort auditParam,
      RagMetrics metricsParam) {
    this.documents = documentsParam;
    this.guardrail = guardrailParam;
    this.audit = auditParam;
    this.metrics = metricsParam;
  }

  /** Sin auditoría (pruebas que no la ejercitan).
   * @param documentsParam repositorio de documentos RAG
   * @param guardrailParam guardarraíl con la caché de respuestas por cohorte */
  public RagVersionActivationService(
      RagVersionActivationPort documentsParam, RagQueryGuardrail guardrailParam) {
    this(documentsParam, guardrailParam, null, null);
  }

  /** Con auditoría pero sin métricas (pruebas que no ejercitan gauges).
   * @param documentsParam repositorio de documentos RAG
   * @param guardrailParam guardarraíl con la caché de respuestas por cohorte
   * @param auditParam auditoría de transiciones de versión */
  public RagVersionActivationService(
      RagVersionActivationPort documentsParam,
      RagQueryGuardrail guardrailParam,
      RagVersionAuditPort auditParam) {
    this(documentsParam, guardrailParam, auditParam, null);
  }

  /** Activa una versión como el sistema.
   * @param documentId versión a activar
   * @param courseCohortId cohorte propietaria
   * @return el documento ya activo, releído de la base */
  @Transactional
  public RagDocument activate(UUID documentId, UUID courseCohortId) {
    return activate(documentId, courseCohortId, RagVersionAuditPort.Actor.system());
  }

  /** Activa atómicamente, audita (también la versión reemplazada) y purga la
   * caché de la cohorte; un documento inexistente o ajeno responde 404.
   * @param documentId versión a activar
   * @param courseCohortId cohorte propietaria
   * @param actor quién pide la activación
   * @return el documento ya activo, releído de la base */
  @Transactional
  public RagDocument activate(
      UUID documentId, UUID courseCohortId, RagVersionAuditPort.Actor actor) {
    if (documentId == null || courseCohortId == null) {
      throw new IllegalArgumentException("documentId y courseCohortId son obligatorios");
    }
    RagDocument before =
        documents.findById(documentId).filter(found -> found.belongsTo(courseCohortId)).orElse(null);
    List<RagDocument> replaced = replacedBy(before, courseCohortId);
    if (before != null && !before.active()) {
      // #3984: solo una versión READY se activa; una retirada responde 409.
      MaterialVersionState.ofIndexed(false, documents.isRetired(documentId))
          .transitionTo(MaterialVersionState.ACTIVE);
      if (!replaced.isEmpty()) {
        MaterialVersionState.ACTIVE.transitionTo(MaterialVersionState.READY);
      }
    }
    // Switch atómico en BD: valida existencia, retiro, fragmentos y versión,
    // desactiva la vigente y activa la nueva. Devuelve el documento releído.
    RagDocument activated = switchTo(courseCohortId, documentId);
    if (before != null && !before.active()) {
      for (RagDocument previous : replaced) {
        record(previous, MaterialVersionState.ACTIVE, MaterialVersionState.READY, actor,
            "Reemplazada por la versión " + activated.version());
        forgetMetrics(previous);
      }
      record(activated, MaterialVersionState.READY, MaterialVersionState.ACTIVE, actor,
          ACTIVATED_BY_TEACHER);
    }
    // CA1: refuerzo. La garantía de no servir la versión anterior la da el
    // docKey del chat (cohorte + fuentes autorizadas); esta purga ocurre dentro
    // del @Transactional, antes del commit, así que por sí sola no la asegura.
    RagCommittedObservation.record(() -> guardrail.invalidateCohort(courseCohortId));

    LOG.info("Shadow Indexing activado [documento={}, cohorte={}]", documentId, courseCohortId);
    return activated;
  }

  /** Retira una versión como el sistema.
   * @param documentId versión a retirar
   * @param courseCohortId cohorte propietaria
   * @return el documento retirado */
  @Transactional
  public RagDocument retire(UUID documentId, UUID courseCohortId) {
    return retire(documentId, courseCohortId, RagVersionAuditPort.Actor.system(), RETIRED_BY_TEACHER);
  }

  /** Retira (idempotente, sin borrar nada), audita y purga la caché (#4664).
   * @param documentId versión a retirar; 404 si no existe o es de otra cohorte
   * @param courseCohortId cohorte propietaria
   * @param actor quién pide el retiro
   * @param reason motivo auditado
   * @return el documento retirado */
  @Transactional
  public RagDocument retire(
      UUID documentId, UUID courseCohortId, RagVersionAuditPort.Actor actor, String reason) {
    RagDocument retired = retireOne(documentId, courseCohortId, actor, reason);
    // Mismo refuerzo que en activate: la garantía la da el docKey del chat.
    RagCommittedObservation.record(() -> guardrail.invalidateCohort(courseCohortId));
    return retired;
  }

  /** Retira varias versiones de la cohorte y purga su caché una sola vez.
   * @param versions versiones a retirar
   * @param courseCohortId cohorte propietaria
   * @param actor quién origina el retiro
   * @param reason motivo auditado
   * @return cuántas versiones se retiraron */
  @Transactional
  public int retireAll(
      List<RagDocument> versions, UUID courseCohortId, RagVersionAuditPort.Actor actor,
      String reason) {
    for (RagDocument version : versions) {
      retireOne(version.id(), courseCohortId, actor, reason);
    }
    if (!versions.isEmpty()) {
      RagCommittedObservation.record(() -> guardrail.invalidateCohort(courseCohortId));
    }
    return versions.size();
  }

  private RagDocument retireOne(
      UUID documentId, UUID courseCohortId, RagVersionAuditPort.Actor actor, String reason) {
    RagDocument document =
        documents
            .findById(documentId)
            .filter(found -> found.belongsTo(courseCohortId))
            .orElseThrow(() -> new RagDocumentNotFoundException(documentId));
    boolean alreadyRetired = documents.isRetired(documentId);
    // retired_at se fija SIEMPRE, también si ya estaba inactivo: un material
    // desactivado (p. ej. reemplazado por Shadow Indexing) seguía siendo
    // reactivable aunque la API lo hubiera retirado. Los materiales retirados
    // antes de V73 no son distinguibles por la migración, así que ese caso
    // histórico sigue siendo reactivable (limitación conocida).
    documents.retire(documentId);
    forgetMetrics(document);
    if (!alreadyRetired) {
      record(document, MaterialVersionState.ofIndexed(document.active(), false),
          MaterialVersionState.RETIRED, actor, reason);
    }
    return document.retire();
  }

  /** Una activación simultánea del mismo material choca con el índice de V75:
   * se responde 409 en vez de dejar dos versiones activas.
   * @param courseCohortId cohorte propietaria
   * @param documentId versión a activar
   * @return el documento ya activo */
  private RagDocument switchTo(UUID courseCohortId, UUID documentId) {
    try {
      return documents.activate(courseCohortId, documentId);
    } catch (DuplicateKeyException concurrent) {
      var conflict =
          new RagDocumentActivationException(
              "Otra activación del mismo material terminó primero; reintentá");
      conflict.initCause(concurrent);
      throw conflict;
    }
  }

  /** @param target la versión pedida, o {@code null} si no es de la cohorte
   * @param courseCohortId cohorte del pedido
   * @return la versión activa del mismo material que la activación reemplaza */
  private List<RagDocument> replacedBy(RagDocument target, UUID courseCohortId) {
    if (target == null || target.contentId() == null || target.contentId().isBlank()) {
      return List.of();
    }
    return documents.findActiveByContent(courseCohortId, target.contentId()).stream()
        .filter(active -> !active.id().equals(target.id()))
        .toList();
  }

  private void record(
      RagDocument document,
      MaterialVersionState from,
      MaterialVersionState to,
      RagVersionAuditPort.Actor actor,
      String reason) {
    if (audit == null) {
      return;
    }
    audit.record(
        new RagVersionAuditPort.Transition(
            new RagVersionAuditPort.VersionRef(
                document.courseCohortId(), document.id(), document.contentId(), document.version()),
            from,
            to,
            actor,
            reason));
  }

  /** Retira el detalle de métricas de una versión retirada o reemplazada, para no
   * dejar gauges huérfanos de material inexistente (auditoría EP-09, T09).
   * @param document versión que deja de estar activa */
  private void forgetMetrics(RagDocument document) {
    if (metrics == null
        || document == null
        || document.contentId() == null
        || document.contentId().isBlank()
        || document.version() < 1) {
      return;
    }
    metrics.forgetMaterialVersion(
        new RagMaterialMetricContext(document.contentId(), document.version()));
  }
}
