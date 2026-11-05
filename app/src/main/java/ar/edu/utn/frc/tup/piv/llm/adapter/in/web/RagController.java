package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DiagramDecodeRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DiagramDecodeResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DocumentChunkPageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.ImageDetectionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.QualityReportResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagChatResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagIngestionJobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionJobService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** `/api/llm/rag/**` — `docs/contracts/llm-service-v1.openapi.yaml` (EP-09).
 * Reusa {@link RagGatewayAuthorization}: scope M2M propio, distinto del tutor
 * (EP-05). La gestión de material también acepta al docente con su sesión del
 * Gateway (T12); el chat sigue siendo solo M2M. Portado de
 * `demoLLMSpringAi/.../controller/RagController.java`. */
@RestController
@RequestMapping("${app.api.private-path}/rag")
public class RagController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.rag.query";


  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_RAG_READ = "llm.rag.read";
  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_RAG_WRITE = "llm.rag.write";
  /**
   * Message prefix returned when a document source does not exist.
   */
  private static final String MISSING_SOURCE_MESSAGE = "Fuente no encontrada: ";
  /**
   * Nombre de cable del parámetro {@code course_cohort_id}.
   */
  private static final String COURSE_COHORT_ID_PARAM = "course_cohort_id";
  /**
   * Tamaño de página por defecto al listar fragmentos de un documento.
   */
  private static final int DEFAULT_CHUNK_PAGE_SIZE = 50;
  /**
   * Tope máximo defensivo de fragmentos retornados en una sola página.
   */
  private static final int MAX_CHUNK_PAGE_SIZE = 200;
  /**
   * Tamaño mínimo permitido para una página de fragmentos.
   */
  private static final int MIN_CHUNK_PAGE_SIZE = 1;

  /**
   * Orquesta la ingesta, indexado y consulta de documentos RAG.
   */
  private final RagIngestionService ingestion;

  /**
   * Resuelve la respuesta del chat contra la base documental RAG.
   */
  private final RagChatService chatService;

  /**
   * Resuelve la identidad del llamador: docente humano o scope M2M propio de
   * RAG.
   */
  private final RagGatewayAuthorization authorization;

  /**
   * Verifica que el llamador sea docente del curso propietario.
   */
  private final CourseAuthorization courseAuthorization;

  /**
   * Fragmentos pendientes de reindexar por documento (#3948).
   */
  private final RagReindexService reindex;

  /**
   * Consulta y reintento de trabajos de ingesta asíncrona (#4008).
   */
  private final RagIngestionJobService jobs;

  /**
   * Activación/retiro de versiones de material e invalidación de caché.
   */
  private final RagVersionActivationService versionActivation;

  /** Colaboradores de gestión documental del controller: reindexado, cola de
   * ingesta y ciclo de vida de versiones.
   * @param reindex fragmentos pendientes de reindexar por documento
   * @param jobs consulta y reintento de trabajos de ingesta
   * @param versionActivation activación/retiro de versiones */
  public record MaterialManagement(
      RagReindexService reindex,
      RagIngestionJobService jobs,
      RagVersionActivationService versionActivation) { }

  /**
   * @param ingestionParam servicio de ingesta y consulta de documentos RAG.
   * @param chatParam servicio de chat RAG.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre la
   *     cohorte.
   * @param materialParam colaboradores de gestión documental del controller
   */
  public RagController(
      RagIngestionService ingestionParam,
      RagChatService chatParam,
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      MaterialManagement materialParam) {
    this.ingestion = ingestionParam;
    this.chatService = chatParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.reindex = materialParam.reindex();
    this.jobs = materialParam.jobs();
    this.versionActivation = materialParam.versionActivation();
  }

  /** Lista los documentos RAG indexados para una cohorte de curso.
   * @param courseCohortId cohorte a consultar.
   * @return documentos de la cohorte. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/documents")
  public List<RagDocumentViewResponse> listDocuments(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    courseAuthorization.requireCourseTeacher(courseCohortId, actor);
    List<RagDocument> documents = ingestion.list(courseCohortId);
    Map<UUID, Integer> pending = pending(documents.stream().map(RagDocument::id).toList());
    return documents.stream()
        .map(document -> RagDocumentViewResponse.from(
            document, pending.getOrDefault(document.id(), 0)))
        .toList();
  }

  /** @param courseCohortId cohorte propietaria del documento.
   * @param file archivo PDF a subir.
   * @param idempotencyKey clave de idempotencia para evitar cargas duplicadas.
   * @return 201 Created con el documento registrado.
   * @throws IOException si no se puede leer el contenido del archivo. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/documents")
  public ResponseEntity<RagDocumentViewResponse> uploadDocument(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId,
      @RequestParam("file") MultipartFile file,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey)
      throws IOException {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    courseAuthorization.requireCourseMutation(courseCohortId, actor);
    // Corta por tamaño antes de materializar el archivo en memoria (#669).
    ingestion.validateDeclaredUploadSize(file.getSize(), file.getOriginalFilename());
    RagDocument document =
        ingestion.upload(
            courseCohortId, file.getOriginalFilename(), file.getBytes(), idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            RagDocumentViewResponse.from(
                document, pending(List.of(document.id())).getOrDefault(document.id(), 0)));
  }

  /** Sube un documento de muestra, para probar el flujo sin adjuntar un PDF.
   * @param courseCohortId cohorte propietaria del documento.
   * @param idempotencyKey clave de idempotencia para evitar cargas duplicadas.
   * @return 201 Created con el documento de muestra registrado.
   * @throws IOException si no se puede leer el contenido de la muestra. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/documents/sample")
  public ResponseEntity<RagDocumentResponse> uploadSample(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey)
      throws IOException {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    courseAuthorization.requireCourseMutation(courseCohortId, actor);
    RagDocument document = ingestion.uploadSample(courseCohortId, idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(RagDocumentResponse.from(document));
  }

  /** Retiro lógico (#672); exige rol docente sobre la cohorte de la fuente.
   * Inexistente o de cohorte ajena responde 404 (no 403), para no filtrar.
   * @param id documento a retirar.
   * @return 204, o 404 si no existe o el actor no administra su cohorte */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/documents/{id}")
  public ResponseEntity<Void> deleteDocument(
      @PathVariable UUID id) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    UUID courseCohortId =
        ingestion
            .get(id)
            .map(RagDocument::courseCohortId)
            .orElseThrow(() -> new RagDocumentNotFoundException(id));
    try {
      courseAuthorization.requireCourseMutation(courseCohortId, actor);
    } catch (CodedException forbidden) {
      var notFound = new RagDocumentNotFoundException(id);
      notFound.initCause(forbidden);
      throw notFound;
    }
    versionActivation.retire(
        id, courseCohortId, auditActor(actor), RagVersionActivationService.RETIRED_BY_TEACHER);
    return ResponseEntity.noContent().build();
  }

  /** Obtiene el último reporte de calidad de una fuente documental (HU #4008).
   * @param id identificador del documento.
   * @return el reporte de calidad, o 404 si no existe */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/documents/{id}/quality-report")
  public ResponseEntity<QualityReportResponse> getQualityReport(@PathVariable UUID id) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    RagDocument doc =
        ingestion
            .get(id)
            .orElseThrow(
                () ->
                    documentNotFound("No existe reporte de calidad para el documento: " + id, id));
    requireCourseTeacherOrNotFound(doc.courseCohortId(), actor, id);
    return ingestion
        .getQualityReport(id)
        .map(QualityReportResponse::from)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () ->
                LlmErrorCode.LLM_RAG_QUALITY_REPORT_NOT_FOUND.exception(
                    "No existe reporte de calidad para el documento: " + id,
                    Map.of("documentId", id.toString())));
  }

  /**
   * Activa una versión del material para la cohorte (Shadow Indexing, HU
   * #4008).
   * @param id documento a activar.
   * @return 200 OK con el documento activado
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/documents/{id}/activate")
  public ResponseEntity<RagDocumentViewResponse> activateDocument(@PathVariable UUID id) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    RagDocument doc =
        ingestion
            .get(id)
            .orElseThrow(
                () ->
                    documentNotFound(MISSING_SOURCE_MESSAGE + id, id));
    requireCourseMutationOrNotFound(doc.courseCohortId(), actor, id);
    RagDocument activated =
        versionActivation.activate(id, doc.courseCohortId(), auditActor(actor));
    int pending = pending(List.of(activated.id())).getOrDefault(activated.id(), 0);
    return ResponseEntity.ok(RagDocumentViewResponse.from(activated, pending));
  }

  /** Lista los fragmentos de texto indexados de un documento, de forma paginada.
   * @param id documento a consultar.
   * @param page número de página (base 0, default 0).
   * @param size tamaño de página (default 50, máx 200).
   * @return fragmentos paginados del documento. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/documents/{id}/chunks")
  public DocumentChunkPageResponse chunks(
      @PathVariable UUID id,
      @RequestParam(name = "page", defaultValue = "0") int page,
      @RequestParam(name = "size", defaultValue = "50") int size) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    authorizeDocument(id, actor);
    int boundedSize = Math.max(MIN_CHUNK_PAGE_SIZE, Math.min(size, MAX_CHUNK_PAGE_SIZE));
    int boundedPage = Math.max(0, page);
    DocumentChunkPage chunkPage = ingestion.getChunks(id, boundedPage, boundedSize);
    return DocumentChunkPageResponse.from(chunkPage);
  }

  /** Detecta las imágenes candidatas a diagrama dentro del PDF de un documento.
   * @param id documento a analizar.
   * @return las imágenes detectadas. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/documents/{id}/images")
  public List<ImageDetectionResponse> images(@PathVariable UUID id) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return ingestion.detectImages(bytes).stream().map(ImageDetectionResponse::from).toList();
  }

  /** Decodifica una imagen del documento a una descripción textual de diagrama.
   * @param id documento propietario de la imagen.
   * @param imageIndex índice de la imagen dentro del documento.
   * @return el resultado de la decodificación. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/documents/{id}/images/{imageIndex}/decode")
  public DiagramDecodeResponse decodeImage(
      @PathVariable UUID id, @PathVariable int imageIndex) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return DiagramDecodeResponse.from(ingestion.decodeImage(bytes, imageIndex));
  }

  /** Indexa la descripción decodificada de un diagrama como contenido buscable
   * del documento.
   * @param id documento propietario del diagrama.
   * @param result descripción decodificada a indexar.
   * @return 201 Created. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/documents/{id}/diagrams")
  public ResponseEntity<Void> indexDiagram(
      @PathVariable UUID id,
      @RequestBody DiagramDecodeRequest result) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    authorizeDocumentMutation(id, actor);
    ingestion.indexDiagram(id, result.toDomain());
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  /** Responde una pregunta contra la base documental RAG de la cohorte.
   * @param body pregunta, cohorte, documentos y conversación asociada.
   * @param idempotencyKey clave de idempotencia para evitar respuestas
   * @return la respuesta generada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/chat")
  public RagChatResponse chat(
      @RequestBody ChatRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    if (body.learnerId() == null) {
      throw CatalogCodes.unprocessable(
          "learner_id es obligatorio", "learner_id", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var actor = authorization.require();
    if (courseAuthorization.requireRagParticipant(body.courseCohortId(), body.learnerId(), actor)) {
      actor = authorization.requireLearner(body.learnerId());
    }
    var request =
        new RagChatService.Request(
            body.courseCohortId(),
            body.learnerId(),
            body.documentIds(),
            body.pregunta(),
            body.conversacionId());
    return RagChatResponse.from(chatService.responder(request, idempotencyKey, actor));
  }

  /** Lista los trabajos de ingesta asíncrona de una cohorte (HU #4008).
   * @param courseCohortId cohorte a consultar.
   * @return lista de trabajos de ingesta */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/jobs")
  public List<RagIngestionJobResponse> listJobs(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    courseAuthorization.requireCourseTeacher(courseCohortId, actor);
    return jobs.findByCourseCohortId(courseCohortId).stream()
        .map(RagIngestionJobResponse::from)
        .toList();
  }

  /** Reintenta un trabajo de ingesta en estado FAILED, o en DEAD_LETTER cuando
   * la causa fue una interrupción del worker (WORKER_INTERRUPTED).
   * @param id identificador del trabajo.
   * @return 200 OK con el trabajo reencolado, o 409 si no es reintentable */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RAG_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/jobs/{id}/retry")
  public ResponseEntity<RagIngestionJobResponse> retryJob(@PathVariable UUID id) {
    CallerIdentity actor = authorization.requirePermittedMaterialManager();
    RagIngestionJob job =
        jobs.findById(id)
            .orElseThrow(
                () ->
                    jobNotFound(id, null));
    try {
      courseAuthorization.requireCourseMutation(job.courseCohortId(), actor);
    } catch (CodedException forbidden) {
      throw jobNotFound(id, forbidden);
    }
    if (!RagIngestionJobService.canRetry(job)) {
      throw LlmErrorCode.LLM_RAG_INGESTION_JOB_NOT_RETRYABLE.exception(
          "Solo se pueden reintentar trabajos en FAILED o en DEAD_LETTER por WORKER_INTERRUPTED"
              + " (estado actual: " + job.state() + ")",
          retryParams(job));
    }
    boolean retried = jobs.retryFailed(id);
    if (!retried) {
      throw LlmErrorCode.LLM_RAG_INGESTION_JOB_NOT_RETRYABLE.exception(
          "No se pudo reintentar el trabajo: " + id, retryParams(job));
    }
    RagIngestionJob updated = jobs.findById(id).orElse(job);
    return ResponseEntity.ok(RagIngestionJobResponse.from(updated));
  }

  /** Resuelve la fuente por id y exige que el actor sea docente del curso dueno
   * de esa fuente: sin esto cualquier docente autenticado podia operar sobre
   * documentos de otro curso (IDOR).
   * @param id documento a resolver.
   * @param actor identidad del llamador.
   */
  private void authorizeDocument(UUID id, CallerIdentity actor) {
    RagDocument document =
        ingestion
            .get(id)
            .orElseThrow(
                () ->
                    documentNotFound(MISSING_SOURCE_MESSAGE + id, id));
    requireCourseTeacherOrNotFound(document.courseCohortId(), actor, id);
  }

  private void authorizeDocumentMutation(UUID id, CallerIdentity actor) {
    RagDocument document =
        ingestion
            .get(id)
            .orElseThrow(
                () -> documentNotFound(MISSING_SOURCE_MESSAGE + id, id));
    requireCourseMutationOrNotFound(document.courseCohortId(), actor, id);
  }

  /**
   * Exige rol docente sobre la cohorte de una fuente; si el actor no lo tiene,
   * responde 404 (RagDocumentNotFoundException) para no filtrar la existencia
   * de material de otra cohorte (IDOR), igual que {@link #deleteDocument}.
   * @param courseCohortId cohorte propietaria de la fuente
   * @param actor identidad del llamador
   * @param id id de la fuente, para el mensaje de no encontrada
   */
  private void requireCourseMutationOrNotFound(UUID courseCohortId, CallerIdentity actor, UUID id) {
    try {
      courseAuthorization.requireCourseMutation(courseCohortId, actor);
    } catch (CodedException forbidden) {
      var notFound = new RagDocumentNotFoundException(id);
      notFound.initCause(forbidden);
      throw notFound;
    }
  }

  private void requireCourseTeacherOrNotFound(UUID courseCohortId, CallerIdentity actor, UUID id) {
    try {
      courseAuthorization.requireCourseTeacher(courseCohortId, actor);
    } catch (CodedException forbidden) {
      var notFound = new RagDocumentNotFoundException(id);
      notFound.initCause(forbidden);
      throw notFound;
    }
  }

  private static CodedException documentNotFound(String detail, UUID id) {
    return LlmErrorCode.LLM_RAG_DOCUMENT_NOT_FOUND.exception(
        detail, Map.of("documentId", id.toString()));
  }

  private static CodedException jobNotFound(UUID id, Throwable cause) {
    Map<String, Object> params = Map.of("jobId", id.toString());
    String detail = "Trabajo de ingesta no encontrado: " + id;
    return cause == null
        ? LlmErrorCode.LLM_RAG_INGESTION_JOB_NOT_FOUND.exception(detail, params)
        : new CodedException(
            LlmErrorCode.LLM_RAG_INGESTION_JOB_NOT_FOUND.code(), detail, params, List.of(), cause);
  }

  private static Map<String, Object> retryParams(RagIngestionJob job) {
    return Map.of("jobId", job.id().toString(), "state", String.valueOf(job.state()));
  }

  private byte[] resolvePdfBytesOrThrow(UUID id) {
    return ingestion
        .getPdfBytes(id)
        .orElseThrow(
            () -> documentNotFound(MISSING_SOURCE_MESSAGE + id, id));
  }

  /** Espejo de `RagChatRequest` del contrato v1.
   * @param courseCohortId cohorte del curso sobre la que se consulta.
   * @param learnerId alumno que hace la consulta, o {@code null}
   * @param documentIds documentos a restringir, o {@code null} para todos
   * @param pregunta pregunta del usuario.
   * @param conversacionId conversación a la que se asocia el intercambio */
  public record ChatRequest(
      @com.fasterxml.jackson.annotation.JsonProperty(COURSE_COHORT_ID_PARAM) UUID courseCohortId,
      @com.fasterxml.jackson.annotation.JsonProperty("learner_id") UUID learnerId,
      @com.fasterxml.jackson.annotation.JsonProperty("document_ids") List<UUID> documentIds,
      String pregunta,
      @com.fasterxml.jackson.annotation.JsonProperty("conversacion_id") UUID conversacionId) { }

  private Map<UUID, Integer> pending(List<UUID> documentIds) {
    return reindex.pendingByDocument(documentIds);
  }

  /** @param actor identidad del docente que pide la transición
   * @return el actor que queda en la auditoría de versiones (#3986) */
  private static RagVersionAuditPort.Actor auditActor(CallerIdentity actor) {
    return new RagVersionAuditPort.Actor(
        actor.delegatedUserId(), actor.requestId(), actor.traceparent());
  }
}
