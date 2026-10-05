package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DiagramDecodeRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DiagramDecodeResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DocumentChunkResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.ImageDetectionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagChatResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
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
import org.springframework.web.server.ResponseStatusException;

/** `/api/llm/rag/**` — `docs/contracts/llm-service-v1.openapi.yaml` (EP-09).
 * Reusa {@link RagGatewayAuthorization}: scope M2M propio, distinto del tutor
 * (EP-05). Portado de `demoLLMSpringAi/.../controller/RagController.java`. */
@RestController
@RequestMapping("${app.api.private-path}/rag")
public class RagController {
  /** Nombre de cable del parámetro {@code course_cohort_id}. */
  private static final String COURSE_COHORT_ID_PARAM = "course_cohort_id";

  /** Orquesta la ingesta, indexado y consulta de documentos RAG. */
  private final RagIngestionService ingestion;

  /** Resuelve la respuesta del chat contra la base documental RAG. */
  private final RagChatService chatService;

  /** Resuelve la identidad del llamador para el scope M2M propio de RAG. */
  private final RagGatewayAuthorization authorization;

  /** Verifica que el llamador sea docente del curso propietario. */
  private final CourseAuthorization courseAuthorization;

  /** Fragmentos pendientes de reindexar por documento (#3948). */
  private final RagReindexService reindex;

  /** Repositorio de trabajos de ingesta asíncrona (#4008). */
  private final RagIngestionJobRepository jobs;

  /** @param ingestionParam servicio de ingesta y consulta de documentos RAG.
   * @param chatParam servicio de chat RAG.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre la cohorte.
   * @param reindexParam fragmentos pendientes de reindexar por documento
   * @param jobsParam repositorio de trabajos de ingesta */
  public RagController(
      RagIngestionService ingestionParam,
      RagChatService chatParam,
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      RagReindexService reindexParam,
      RagIngestionJobRepository jobsParam) {
    this.ingestion = ingestionParam;
    this.chatService = chatParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.reindex = reindexParam;
    this.jobs = jobsParam;
  }

  /** Constructor de compatibilidad sin repositorio de trabajos.
   * @param ingestionParam servicio de ingesta
   * @param chatParam servicio de chat
   * @param authorizationParam autorización
   * @param courseAuthorizationParam autorización de curso
   * @param reindexParam reindexación */
  public RagController(
      RagIngestionService ingestionParam,
      RagChatService chatParam,
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      RagReindexService reindexParam) {
    this(
        ingestionParam,
        chatParam,
        authorizationParam,
        courseAuthorizationParam,
        reindexParam,
        null);
  }

  /** Lista los documentos RAG indexados para una cohorte de curso.
   * @param courseCohortId cohorte a consultar.
   * @return documentos de la cohorte. */
  @GetMapping("/documents")
  public List<RagDocumentViewResponse> listDocuments(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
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
  @PostMapping("/documents")
  public ResponseEntity<RagDocumentViewResponse> uploadDocument(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId,
      @RequestParam("file") MultipartFile file,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey)
      throws IOException {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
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
  @PostMapping("/documents/sample")
  public ResponseEntity<RagDocumentResponse> uploadSample(
      @RequestParam(COURSE_COHORT_ID_PARAM) UUID courseCohortId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey)
      throws IOException {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
    RagDocument document = ingestion.uploadSample(courseCohortId, idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(RagDocumentResponse.from(document));
  }

  /** Retiro lógico (#672); exige rol docente sobre la cohorte de la fuente.
   * Inexistente o de cohorte ajena responde 404 (no 403), para no filtrar.
   * @param id documento a retirar.
   * @return 204, o 404 si no existe o el actor no administra su cohorte */
  @DeleteMapping("/documents/{id}")
  public ResponseEntity<Void> deleteDocument(
      @PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    UUID courseCohortId =
        ingestion
            .get(id)
            .map(RagDocument::courseCohortId)
            .orElseThrow(() -> new RagDocumentNotFoundException(id));
    try {
      courseAuthorization.requireTeacher(courseCohortId, actor);
    } catch (ResponseStatusException forbidden) {
      var notFound = new RagDocumentNotFoundException(id);
      notFound.initCause(forbidden);
      throw notFound;
    }
    ingestion.retire(id, courseCohortId);
    return ResponseEntity.noContent().build();
  }

  /** Obtiene el último reporte de calidad de una fuente documental (HU #4008).
   * @param id identificador del documento.
   * @return el reporte de calidad, o 404 si no existe */
  @GetMapping("/documents/{id}/quality-report")
  public ResponseEntity<QualityReport> getQualityReport(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    return ingestion
        .getQualityReport(id)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "No existe reporte de calidad para el documento: " + id));
  }

  /** Activa una versión del material para la cohorte (Shadow Indexing, HU #4008).
   * @param id documento a activar.
   * @return 200 OK con el documento activado */
  @PostMapping("/documents/{id}/activate")
  public ResponseEntity<RagDocument> activateDocument(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    RagDocument doc =
        ingestion
            .get(id)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Fuente no encontrada: " + id));
    courseAuthorization.requireTeacher(doc.courseCohortId(), actor);
    ingestion.activate(id, doc.courseCohortId());
    return ResponseEntity.ok(ingestion.get(id).orElse(doc));
  }

  /** Lista los fragmentos de texto indexados de un documento.
   * @param id documento a consultar.
   * @return los fragmentos del documento. */
  @GetMapping("/documents/{id}/chunks")
  public List<DocumentChunkResponse> chunks(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    return ingestion.getChunks(id).stream().map(DocumentChunkResponse::from).toList();
  }

  /** Detecta las imágenes candidatas a diagrama dentro del PDF de un documento.
   * @param id documento a analizar.
   * @return las imágenes detectadas. */
  @GetMapping("/documents/{id}/images")
  public List<ImageDetectionResponse> images(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return ingestion.detectImages(bytes).stream().map(ImageDetectionResponse::from).toList();
  }

  /** Decodifica una imagen del documento a una descripción textual de diagrama.
   * @param id documento propietario de la imagen.
   * @param imageIndex índice de la imagen dentro del documento.
   * @return el resultado de la decodificación. */
  @PostMapping("/documents/{id}/images/{imageIndex}/decode")
  public DiagramDecodeResponse decodeImage(
      @PathVariable UUID id, @PathVariable int imageIndex) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return DiagramDecodeResponse.from(ingestion.decodeImage(bytes, imageIndex));
  }

  /** Indexa la descripción decodificada de un diagrama como contenido buscable
   * del documento.
   * @param id documento propietario del diagrama.
   * @param result descripción decodificada a indexar.
   * @return 201 Created. */
  @PostMapping("/documents/{id}/diagrams")
  public ResponseEntity<Void> indexDiagram(
      @PathVariable UUID id,
      @RequestBody DiagramDecodeRequest result) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    ingestion.indexDiagram(id, result.toDomain());
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  /** Responde una pregunta contra la base documental RAG de la cohorte.
   * @param body pregunta, cohorte, documentos y conversación asociada.
   * @param idempotencyKey clave de idempotencia para evitar respuestas
   * @return la respuesta generada. */
  @PostMapping("/chat")
  public RagChatResponse chat(
      @RequestBody ChatRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorization.require();
    courseAuthorization.requireTeacher(body.courseCohortId(), actor);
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
  @GetMapping("/jobs")
  public List<RagIngestionJobView> listJobs(@RequestParam UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
    if (jobs == null) {
      return List.of();
    }
    return jobs.findByCourseCohortId(courseCohortId).stream()
        .map(RagIngestionJobView::fromDomain)
        .toList();
  }

  /** Reintenta un trabajo de ingesta en estado FAILED (HU #4008).
   * @param id identificador del trabajo.
   * @return 200 OK con el trabajo reencolado, o 409 si no está en estado FAILED */
  @PostMapping("/jobs/{id}/retry")
  public ResponseEntity<RagIngestionJobView> retryJob(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    if (jobs == null) {
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR, "Repositorio de trabajos no disponible");
    }
    RagIngestionJob job =
        jobs.findById(id)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Trabajo de ingesta no encontrado: " + id));
    courseAuthorization.requireTeacher(job.courseCohortId(), actor);
    if (job.state() != RagJobState.FAILED) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Solo se pueden reintentar trabajos en estado FAILED (estado actual: " + job.state() + ")");
    }
    boolean retried = jobs.retryFailed(id);
    if (!retried) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "No se pudo reintentar el trabajo: " + id);
    }
    RagIngestionJob updated = jobs.findById(id).orElse(job);
    return ResponseEntity.ok(RagIngestionJobView.fromDomain(updated));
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
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Fuente no encontrada: " + id));
    courseAuthorization.requireTeacher(document.courseCohortId(), actor);
  }

  private byte[] resolvePdfBytesOrThrow(UUID id) {
    return ingestion
        .getPdfBytes(id)
        .orElseThrow(
            () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Fuente no encontrada: " + id));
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

  /** Vista de un trabajo de ingesta para la interfaz docente (HU #4008).
   * @param id identificador del trabajo
   * @param courseCohortId cohorte propietaria
   * @param contentId identificador del contenido
   * @param sourceType tipo de origen (FILE, LINK, VIDEO)
   * @param url URL de descarga o enlace
   * @param version versión del material
   * @param state estado del trabajo
   * @param attempts intentos consumidos
   * @param documentId documento resultante si terminó bien, o {@code null}
   * @param lastError último error registrado si lo hubo */
  public record RagIngestionJobView(
      UUID id,
      UUID courseCohortId,
      String contentId,
      String sourceType,
      String url,
      int version,
      String state,
      int attempts,
      UUID documentId,
      String lastError) {

    /** Mapea un trabajo de dominio a su vista de API.
     * @param job trabajo de dominio
     * @return vista del trabajo */
    public static RagIngestionJobView fromDomain(RagIngestionJob job) {
      return new RagIngestionJobView(
          job.id(),
          job.courseCohortId(),
          job.contentId(),
          job.sourceType().name(),
          job.url(),
          job.version(),
          job.state().name(),
          job.attempts(),
          job.documentId(),
          job.lastError());
    }
  }
}
