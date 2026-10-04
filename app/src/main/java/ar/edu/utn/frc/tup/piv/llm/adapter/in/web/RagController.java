package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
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

  /** @param ingestionParam servicio de ingesta y consulta de documentos RAG.
   * @param chatParam servicio de chat RAG.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public RagController(
      RagIngestionService ingestionParam,
      RagChatService chatParam,
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this(ingestionParam, chatParam, authorizationParam, courseAuthorizationParam, null);
  }

  /** @param ingestionParam servicio de ingesta y consulta de documentos RAG.
   * @param chatParam servicio de chat RAG.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre la cohorte.
   * @param reindexParam fragmentos pendientes de reindexar, o {@code null} si no
   *     se informan */
  @org.springframework.beans.factory.annotation.Autowired
  public RagController(
      RagIngestionService ingestionParam,
      RagChatService chatParam,
      RagGatewayAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      RagReindexService reindexParam) {
    this.ingestion = ingestionParam;
    this.chatService = chatParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.reindex = reindexParam;
  }

  /** Lista los documentos RAG indexados para una cohorte de curso.
   * @param courseCohortId cohorte a consultar.
   * @return documentos de la cohorte. */
  @GetMapping("/documents")
  public List<RagDocumentView> listDocuments(
      @RequestParam UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
    List<RagDocument> documents = ingestion.list(courseCohortId);
    Map<UUID, Integer> pending = pending(documents.stream().map(RagDocument::id).toList());
    return documents.stream()
        .map(document -> new RagDocumentView(document, pending.getOrDefault(document.id(), 0)))
        .toList();
  }

  /** @param courseCohortId cohorte propietaria del documento.
   * @param file archivo PDF a subir.
   * @param idempotencyKey clave de idempotencia para evitar cargas duplicadas.
   * @return 201 Created con el documento registrado.
   * @throws IOException si no se puede leer el contenido del archivo. */
  @PostMapping("/documents")
  public ResponseEntity<RagDocumentView> uploadDocument(
      @RequestParam UUID courseCohortId,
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
            new RagDocumentView(
                document, pending(List.of(document.id())).getOrDefault(document.id(), 0)));
  }

  /** Sube un documento de muestra, para probar el flujo sin adjuntar un PDF.
   * @param courseCohortId cohorte propietaria del documento.
   * @param idempotencyKey clave de idempotencia para evitar cargas duplicadas.
   * @return 201 Created con el documento de muestra registrado.
   * @throws IOException si no se puede leer el contenido de la muestra. */
  @PostMapping("/documents/sample")
  public ResponseEntity<RagDocument> uploadSample(
      @RequestParam UUID courseCohortId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey)
      throws IOException {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseCohortId, actor);
    RagDocument document = ingestion.uploadSample(courseCohortId, idempotencyKey, actor);
    return ResponseEntity.status(HttpStatus.CREATED).body(document);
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

  /** Lista los fragmentos de texto indexados de un documento.
   * @param id documento a consultar.
   * @return los fragmentos del documento. */
  @GetMapping("/documents/{id}/chunks")
  public List<DocumentChunk> chunks(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    return ingestion.getChunks(id);
  }

  /** Detecta las imágenes candidatas a diagrama dentro del PDF de un documento.
   * @param id documento a analizar.
   * @return las imágenes detectadas. */
  @GetMapping("/documents/{id}/images")
  public List<ImageDetection> images(@PathVariable UUID id) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return ingestion.detectImages(bytes);
  }

  /** Decodifica una imagen del documento a una descripción textual de diagrama.
   * @param id documento propietario de la imagen.
   * @param imageIndex índice de la imagen dentro del documento.
   * @return el resultado de la decodificación. */
  @PostMapping("/documents/{id}/images/{imageIndex}/decode")
  public DiagramDecodeResult decodeImage(
      @PathVariable UUID id, @PathVariable int imageIndex) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    byte[] bytes = resolvePdfBytesOrThrow(id);
    return ingestion.decodeImage(bytes, imageIndex);
  }

  /** Indexa la descripción decodificada de un diagrama como contenido buscable
   * del documento.
   * @param id documento propietario del diagrama.
   * @param result descripción decodificada a indexar.
   * @return 201 Created. */
  @PostMapping("/documents/{id}/diagrams")
  public ResponseEntity<Void> indexDiagram(
      @PathVariable UUID id,
      @RequestBody DiagramDecodeResult result) {
    CallerIdentity actor = authorization.require();
    authorizeDocument(id, actor);
    ingestion.indexDiagram(id, result);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  /** Responde una pregunta contra la base documental RAG de la cohorte.
   * @param body pregunta, cohorte, documentos y conversación asociada.
   * @param idempotencyKey clave de idempotencia para evitar respuestas
   * @return la respuesta generada. */
  @PostMapping("/chat")
  public RagChatService.Response chat(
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
    return chatService.responder(request, idempotencyKey, actor);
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
      UUID courseCohortId,
      UUID learnerId,
      List<UUID> documentIds,
      String pregunta,
      UUID conversacionId) { }

  private Map<UUID, Integer> pending(List<UUID> documentIds) {
    return reindex == null ? Map.of() : reindex.pendingByDocument(documentIds);
  }

  /** Documento RAG más el avance de su indexación (#3948): los campos del
   * documento van al mismo nivel que siempre; {@code pendingChunks} se agrega.
   * @param document el documento
   * @param pendingChunks fragmentos todavía sin vector del modelo activo (0 = completo) */
  public record RagDocumentView(
      @com.fasterxml.jackson.annotation.JsonUnwrapped RagDocument document, int pendingChunks) { }

}
