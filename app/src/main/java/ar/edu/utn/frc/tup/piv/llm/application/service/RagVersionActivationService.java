package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Coordina el ciclo de vida de las versiones de material (HU #4008):
 * activación atómica y retiro, invalidando la caché de consultas de la cohorte
 * (Tarea #4664). El switch atómico vive en
 * {@link RagDocumentRepository#activate}; acá se valida la pertenencia a la
 * cohorte y se purga la caché. */
@Service
public class RagVersionActivationService {
  /** Traza de activaciones y retiros de versiones. */
  private static final Logger LOG = LoggerFactory.getLogger(RagVersionActivationService.class);

  /** Repositorio de documentos RAG, dueño del switch atómico. */
  private final RagDocumentRepository documents;
  /** Caché de respuestas a invalidar tras cada cambio de versión. */
  private final RagQueryGuardrail guardrail;

  /** @param documentsParam repositorio de documentos RAG
   * @param guardrailParam guardarraíl con la caché de respuestas por cohorte */
  public RagVersionActivationService(
      RagDocumentRepository documentsParam, RagQueryGuardrail guardrailParam) {
    this.documents = documentsParam;
    this.guardrail = guardrailParam;
  }

  /** Activa atómicamente una versión y purga la caché de la cohorte.
   * @param documentId versión a activar
   * @param courseCohortId cohorte propietaria
   * @return el documento ya activo
   * @throws RagDocumentNotFoundException si el documento no existe
   * @throws RagDocumentActivationException si no es activable */
  @Transactional
  public RagDocument activate(UUID documentId, UUID courseCohortId) {
    if (documentId == null || courseCohortId == null) {
      throw new IllegalArgumentException("documentId y courseCohortId son obligatorios");
    }
    RagDocument target =
        documents.findById(documentId).orElseThrow(() -> new RagDocumentNotFoundException(documentId));
    if (!target.belongsTo(courseCohortId)) {
      throw new RagDocumentActivationException("El documento no pertenece a la cohorte indicada");
    }
    if (target.chunkCount() <= 0) {
      throw new RagDocumentActivationException(
          "No se puede activar un documento sin fragmentos indexados");
    }

    // Switch atómico en BD: desactiva la versión vigente y activa la nueva.
    documents.activate(courseCohortId, documentId);
    // CA1: ninguna consulta posterior puede servirse de la versión anterior.
    guardrail.invalidateCohort(courseCohortId);

    LOG.info("Shadow Indexing activado [documento={}, cohorte={}]", documentId, courseCohortId);
    return new RagDocument(target.identity(), target.metadata(), new RagDocument.Lifecycle(true));
  }

  /** Retira lógicamente una versión y purga la caché de la cohorte (Tarea
   * #4664). Idempotente y sin borrar fila, chunks ni PDF.
   * @param documentId versión a retirar
   * @param courseCohortId cohorte propietaria
   * @return el documento retirado
   * @throws RagDocumentNotFoundException si no existe o no es de esa cohorte */
  @Transactional
  public RagDocument retire(UUID documentId, UUID courseCohortId) {
    RagDocument document =
        documents
            .findById(documentId)
            .filter(found -> found.belongsTo(courseCohortId))
            .orElseThrow(() -> new RagDocumentNotFoundException(documentId));
    // retired_at se fija SIEMPRE, también si ya estaba inactivo: un material
    // desactivado (p. ej. reemplazado por Shadow Indexing) seguía siendo
    // reactivable aunque la API lo hubiera retirado. Los materiales retirados
    // antes de V73 no son distinguibles por la migración, así que ese caso
    // histórico sigue siendo reactivable (limitación conocida).
    documents.retire(documentId);
    guardrail.invalidateCohort(courseCohortId);
    return document.retire();
  }
}
