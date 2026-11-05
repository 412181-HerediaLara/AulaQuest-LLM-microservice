package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TestCourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RagController;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.DiagramDecodeRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.QualityReportResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagChatResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagDocumentViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagIngestionJobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionJobService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

class RagControllerTest {
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  @Test
  void authorizesAndAppliesTheTeacherCourseBeforeListingDocuments() {
    RagIngestionService ingestion = mock(RagIngestionService.class);
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    HttpHeaders headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID courseCohortId = UUID.randomUUID();
    List<RagDocument> expected = List.of(sampleDocument());
    when(ingestion.list(courseCohortId)).thenReturn(expected);
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    List<RagDocumentViewResponse> result =
        controller.listDocuments(courseCohortId);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).courseCohortId()).isEqualTo(expected.get(0).courseCohortId());
    assertThat(result.get(0).fileName()).isEqualTo(expected.get(0).fileName());
    assertThat(result.get(0).pendingReindexChunks()).isZero();
    InOrder order = Mockito.inOrder(authorization, courses, ingestion);
    order.verify(authorization).requirePermittedMaterialManager();
    order.verify(courses).requireCourseTeacher(courseCohortId, actor);
    order.verify(ingestion).list(courseCohortId);
  }

  @Test
  void authorizesAndUploadsADocument() throws Exception {
    RagIngestionService ingestion = mock(RagIngestionService.class);
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    HttpHeaders headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID courseCohortId = UUID.randomUUID();
    MockMultipartFile file =
        new MockMultipartFile("file", "docker.pdf", "application/pdf", "contenido".getBytes());
    RagDocument expected = sampleDocument();
    when(ingestion.upload(
            ArgumentMatchers.eq(courseCohortId),
            ArgumentMatchers.eq("docker.pdf"),
            any(byte[].class),
            any(UUID.class),
            ArgumentMatchers.eq(actor)))
        .thenReturn(expected);
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    ResponseEntity<RagDocumentViewResponse> response =
        controller.uploadDocument(courseCohortId, file, UUID.randomUUID());

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody().fileName()).isEqualTo(expected.fileName());
    InOrder order = Mockito.inOrder(authorization, courses, ingestion);
    order.verify(authorization).requirePermittedMaterialManager();
    order.verify(courses).requireCourseMutation(courseCohortId, actor);
    order
        .verify(ingestion)
        .upload(
            ArgumentMatchers.eq(courseCohortId),
            ArgumentMatchers.eq("docker.pdf"),
            any(byte[].class),
            any(UUID.class),
            ArgumentMatchers.eq(actor));
  }

  @Test
  void authorizesAndUploadsSampleDocument() throws Exception {
    RagIngestionService ingestion = mock(RagIngestionService.class);
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    HttpHeaders headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID courseCohortId = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    RagDocument expected = sampleDocument();
    when(ingestion.uploadSample(courseCohortId, idempotencyKey, actor)).thenReturn(expected);
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    ResponseEntity<RagDocumentResponse> response =
        controller.uploadSample(courseCohortId, idempotencyKey);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody().fileName()).isEqualTo(expected.fileName());
    verify(authorization).requirePermittedMaterialManager();
    verify(courses).requireCourseMutation(courseCohortId, actor);
    verify(ingestion).uploadSample(courseCohortId, idempotencyKey, actor);
  }

  @Test
  void uploadReturnsTheFourAcceptedFieldsAssociatedToTheTeacherCourse() throws Exception {
    RagIngestionService ingestion = mock(RagIngestionService.class);
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    HttpHeaders headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID courseCohortId = UUID.randomUUID();
    MockMultipartFile file =
        new MockMultipartFile("file", "docker.pdf", "application/pdf", "contenido".getBytes());
    RagDocument expected =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), courseCohortId, OffsetDateTime.now()),
            new RagDocument.Metadata("docker.pdf", 1000, 5, 3, "preview"),
            new RagDocument.Lifecycle(true));
    when(ingestion.upload(
            ArgumentMatchers.eq(courseCohortId),
            ArgumentMatchers.eq("docker.pdf"),
            any(byte[].class),
            any(UUID.class),
            ArgumentMatchers.eq(actor)))
        .thenReturn(expected);
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    ResponseEntity<RagDocumentViewResponse> response =
        controller.uploadDocument(courseCohortId, file, UUID.randomUUID());

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    RagDocumentViewResponse body = response.getBody();
    assertThat(body).isNotNull();
    assertThat(body.courseCohortId()).isEqualTo(courseCohortId);
    assertThat(body.fileName()).isEqualTo("docker.pdf");
    assertThat(body.pageCount()).isEqualTo(5);
    assertThat(body.chunkCount()).isEqualTo(3);
    assertThat(body.previewText()).isEqualTo("preview");
    verify(courses).requireCourseMutation(courseCohortId, actor);
  }

  @Test
  void authorizesTheTeacherOnTheDocumentCohortBeforeRetiringIt() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var versionActivation = mock(RagVersionActivationService.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    RagDocument document = sampleDocument();
    when(ingestion.get(document.id())).thenReturn(Optional.of(document));
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), versionActivation));

    var response = controller.deleteDocument(document.id());

    assertThat(response.getStatusCode().value()).isEqualTo(204);
    var order = Mockito.inOrder(authorization, courses, versionActivation);
    order.verify(authorization).requirePermittedMaterialManager();
    order.verify(courses).requireCourseMutation(document.courseCohortId(), actor);
    order.verify(versionActivation)
        .retire(eq(document.id()), eq(document.courseCohortId()), any(), any());
  }

  @Test
  void retiringADocumentOfACohortTheActorDoesNotManageLooksLikeNotFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var versionActivation = mock(RagVersionActivationService.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    RagDocument document = sampleDocument();
    when(ingestion.get(document.id())).thenReturn(Optional.of(document));
    Mockito.doThrow(
            LlmErrorCode.FORBIDDEN.exception("El actor no puede administrar este curso"))
        .when(courses)
        .requireCourseMutation(document.courseCohortId(), actor);
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), versionActivation));

    // 404 y no 403: no se filtra la existencia de material de otra cohorte.
    assertThatThrownBy(() -> controller.deleteDocument(document.id()))
        .isInstanceOf(RagDocumentNotFoundException.class);
    verify(versionActivation, never()).retire(any(), any(), any(), any());
  }

  @Test
  void retiringAnUnknownDocumentIsNotFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var versionActivation = mock(RagVersionActivationService.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), versionActivation));

    assertThatThrownBy(() -> controller.deleteDocument(id))
        .isInstanceOf(RagDocumentNotFoundException.class)
        .hasMessageContaining(id.toString());
    verify(courses, never())
        .requireCourseMutation(any(UUID.class), any(CallerIdentity.class));
    verify(versionActivation, never()).retire(any(), any(), any(), any());
  }

  @Test
  void deleteRejectsADocumentFromAnotherCourseAndDoesNotDeactivateIt() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var versionActivation = mock(RagVersionActivationService.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    org.mockito.Mockito.doThrow(
            LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(courses)
        .requireCourseMutation(any(UUID.class), any(CallerIdentity.class));
    RagController controller =
        new RagController(ingestion, mock(RagChatService.class), authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), versionActivation));

    // Tras #672 el 403 de requireTeacher se traduce a 404 para no filtrar existencia, y el retiro
    // pasa por retire(id, cohorte) en vez de deactivate(id).
    assertThatThrownBy(() -> controller.deleteDocument(id))
        .isInstanceOf(RagDocumentNotFoundException.class);
    verify(versionActivation, never()).retire(any(), any(), any(), any());
  }

  @Test
  void documentScopedEndpointsReturn404WhenTheDocumentDoesNotExist() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.chunks(id, 0, 50))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.images(id))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.decodeImage(id, 0))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.indexDiagram(
            id, DiagramDecodeRequest.from(DiagramDecodeResult.vacio(0))))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void returnsChunksOfADocument() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    var expected =
        List.of(
            DocumentChunk.of(
                new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), id),
                new DocumentChunk.Location("doc.pdf", 1, 0),
                new DocumentChunk.Content("contenido", 0.0)));
    when(ingestion.getChunks(id, 0, 50)).thenReturn(DocumentChunkPage.of(expected, 0, 50, 1));
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var result = controller.chunks(id, 0, 50);

    assertThat(result.page()).isZero();
    assertThat(result.size()).isEqualTo(50);
    assertThat(result.totalElements()).isEqualTo(1);
    assertThat(result.totalPages()).isEqualTo(1);
    assertThat(result.content()).hasSize(1);
    assertThat(result.content().get(0).documentId()).isEqualTo(id);
    assertThat(result.content().get(0).documentName()).isEqualTo("doc.pdf");
    assertThat(result.content().get(0).pageNumber()).isEqualTo(1);
    assertThat(result.content().get(0).content()).isEqualTo("contenido");
    assertThat(result.content().get(0).similarityScore()).isZero();
  }

  @Test
  void chunksNormalizesNegativePageAndClampsSize() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    when(ingestion.getChunks(id, 0, 200)).thenReturn(DocumentChunkPage.of(List.of(), 0, 200, 0));
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var result = controller.chunks(id, -3, 500);

    verify(ingestion).getChunks(id, 0, 200);
    assertThat(result.page()).isZero();
    assertThat(result.size()).isEqualTo(200);
    assertThat(result.content()).isEmpty();
  }

  @Test
  void chunksEnforcesMinimumSizeOfOne() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    when(ingestion.getChunks(id, 2, 1)).thenReturn(DocumentChunkPage.of(List.of(), 2, 1, 0));
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var result = controller.chunks(id, 2, 0);

    verify(ingestion).getChunks(id, 2, 1);
    assertThat(result.page()).isEqualTo(2);
    assertThat(result.size()).isEqualTo(1);
  }

  @Test
  void returnsImagesWhenTheDocumentHasPdfBytes() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    byte[] bytes = "pdf".getBytes();
    when(ingestion.getPdfBytes(id)).thenReturn(Optional.of(bytes));
    var expected = List.of(new ImageDetection(0, 1, new ImageDetection.Size(200, 200), "png", "data:...", "Figura 1"));
    when(ingestion.detectImages(bytes)).thenReturn(expected);
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var result = controller.images(id);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).imageIndex()).isZero();
    assertThat(result.get(0).pageNumber()).isEqualTo(1);
    assertThat(result.get(0).size().width()).isEqualTo(200);
    assertThat(result.get(0).base64Data()).isEqualTo("data:...");
    assertThat(result.get(0).titleHint()).isEqualTo("Figura 1");
  }

  @Test
  void imagesReturns404WhenTheDocumentHasNoPdfBytes() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    when(ingestion.getPdfBytes(id)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.images(id))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND);
              assertThat(e.code()).isEqualTo("LLM_RAG_DOCUMENT_NOT_FOUND");
              assertThat(e.params()).containsEntry("documentId", id.toString());
            });
    verify(ingestion, never()).detectImages(any());
  }

  @Test
  void decodesAnImageWhenTheDocumentHasPdfBytes() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    byte[] bytes = "pdf".getBytes();
    when(ingestion.getPdfBytes(id)).thenReturn(Optional.of(bytes));
    var expected = DiagramDecodeResult.vacio(0);
    when(ingestion.decodeImage(bytes, 0)).thenReturn(expected);
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var result = controller.decodeImage(id, 0);

    assertThat(result.imageIndex()).isZero();
    assertThat(result.classification().tipoDiagrama())
        .isEqualTo(DiagramDecodeResult.TIPO_DESCONOCIDO);
    assertThat(result.elementosEncontrados()).isEmpty();
  }

  @Test
  void authorizesBeforeIndexingADiagram() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.of(document(id)));
    var result = DiagramDecodeResult.vacio(0);
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var request = DiagramDecodeRequest.from(result);
    var response = controller.indexDiagram(id, request);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    verify(courses).requireCourseMutation(any(UUID.class), ArgumentMatchers.eq(actor));
    verify(ingestion).indexDiagram(id, result);
  }

  @Test
  void authorizesBeforeChatting() {
    var chat = mock(RagChatService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var headers = new HttpHeaders();
    when(authorization.require()).thenReturn(actor);
    var idempotencyKey = UUID.randomUUID();
    var body =
        new RagController.ChatRequest(
            UUID.randomUUID(),
            UUID.randomUUID(),
            List.of(UUID.randomUUID()),
            "¿qué es Docker?",
            null);
    var expected =
        new RagChatService.Response(
            new RagChatService.Answer("respuesta", "OK", null),
            new RagChatService.Usage(5, false, "Profesor Tutor Pedagógico"),
            new RagChatService.Sources(List.of(), UUID.randomUUID()));
    when(chat.responder(
            any(),
            org.mockito.ArgumentMatchers.eq(idempotencyKey),
            org.mockito.ArgumentMatchers.eq(actor)))
        .thenReturn(expected);
    RagController controller =
        new RagController(mock(RagIngestionService.class), chat, authorization, courses, new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    var response = controller.chat(body, idempotencyKey);

    assertThat(response).isEqualTo(RagChatResponse.from(expected));
    var order = Mockito.inOrder(authorization, courses, chat);
    order.verify(authorization).require();
    order.verify(courses).requireRagParticipant(body.courseCohortId(), body.learnerId(), actor);
    order
        .verify(chat)
        .responder(
            any(),
            org.mockito.ArgumentMatchers.eq(idempotencyKey),
            org.mockito.ArgumentMatchers.eq(actor));
  }

  @Test
  void rejectsChatWithoutLearnerIdBeforeAuthorizing() {
    var chat = mock(RagChatService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var body =
        new RagController.ChatRequest(
            UUID.randomUUID(), null, List.of(UUID.randomUUID()), "¿qué es Docker?", null);
    RagController controller =
        new RagController(mock(RagIngestionService.class), chat, authorization, courses,
            new RagController.MaterialManagement(mock(RagReindexService.class),
                mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.chat(body, UUID.randomUUID()))
        .isInstanceOfSatisfying(
            CodedException.class,
            ex -> {
              assertThat(ex.code()).isEqualTo("VALIDATION_ERROR");
              assertThat(ex.httpStatus()).isEqualTo(422);
              assertThat(ex.errors()).singleElement()
                  .satisfies(error -> assertThat(error.get("field")).isEqualTo("learner_id"));
            });
    verify(authorization, never()).require();
    verify(chat, never()).responder(any(), any(), any());
  }

  @Test
  void getQualityReportReturns200WhenFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    RagDocument doc = document(id);
    when(ingestion.get(id)).thenReturn(Optional.of(doc));
    QualityReport report =
        new QualityReport(id, doc.courseCohortId(), "mat-1", 1, 10, 500.0, 0.01, 0, 100, true, null);
    when(ingestion.getQualityReport(id)).thenReturn(Optional.of(report));
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    ResponseEntity<QualityReportResponse> response = controller.getQualityReport(id);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isEqualTo(QualityReportResponse.from(report));
    verify(courses).requireCourseTeacher(doc.courseCohortId(), actor);
    verify(ingestion).getQualityReport(id);
  }

  @Test
  void getQualityReportThrows404WhenReportNotFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    RagDocument doc = document(id);
    when(ingestion.get(id)).thenReturn(Optional.of(doc));
    when(ingestion.getQualityReport(id)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.getQualityReport(id))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThatThrownBy(() -> controller.getQualityReport(id))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo("LLM_RAG_QUALITY_REPORT_NOT_FOUND"));
  }

  @Test
  void activateDocumentReturns200WithActivatedDocument() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var versionActivation = mock(RagVersionActivationService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    RagDocument doc = document(id);
    RagDocument activatedDoc =
        new RagDocument(doc.identity(), doc.metadata(), new RagDocument.Lifecycle(true));
    when(ingestion.get(id)).thenReturn(Optional.of(doc));
    when(versionActivation.activate(eq(id), eq(doc.courseCohortId()), any()))
        .thenReturn(activatedDoc);
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), versionActivation));

    ResponseEntity<RagDocumentViewResponse> response = controller.activateDocument(id);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isEqualTo(RagDocumentViewResponse.from(activatedDoc, 0));
    verify(courses).requireCourseMutation(doc.courseCohortId(), actor);
    verify(versionActivation).activate(eq(id), eq(doc.courseCohortId()), any());
  }

  @Test
  void activateDocumentThrows404WhenDocumentNotFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID id = UUID.randomUUID();
    when(ingestion.get(id)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(
            ingestion,
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(mock(RagReindexService.class), mock(RagIngestionJobService.class), mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.activateDocument(id))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void listJobsReturnsJobsForCourseCohort() {
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID cohortId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, cohortId),
            new RagIngestionJob.Source(
                "cnt-1",
                SourceType.FILE,
                "http://example.com/file.pdf",
                null,
                1,
                null),
            new RagIngestionJob.Progress(RagJobState.SUCCEEDED, 1, UUID.randomUUID(), null));
    when(jobs.findByCourseCohortId(cohortId)).thenReturn(List.of(job));
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    List<RagIngestionJobResponse> result = controller.listJobs(cohortId);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).id()).isEqualTo(jobId);
    assertThat(result.get(0).state()).isEqualTo("SUCCEEDED");
    verify(courses).requireCourseTeacher(cohortId, actor);
  }

  @Test
  void retryJobReturns200WhenJobFailedAndRetrySucceeds() {
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID jobId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    RagIngestionJob failedJob =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, cohortId),
            new RagIngestionJob.Source(
                "cnt-1",
                SourceType.FILE,
                "http://example.com/file.pdf",
                null,
                1,
                null),
            new RagIngestionJob.Progress(RagJobState.FAILED, 3, null, "Download timeout"));
    RagIngestionJob retriedJob =
        new RagIngestionJob(
            failedJob.identity(),
            failedJob.source(),
            new RagIngestionJob.Progress(RagJobState.QUEUED, 3, null, null));
    when(jobs.findById(jobId)).thenReturn(Optional.of(failedJob), Optional.of(retriedJob));
    when(jobs.retryFailed(jobId)).thenReturn(true);
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    ResponseEntity<RagIngestionJobResponse> response = controller.retryJob(jobId);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    verify(courses).requireCourseMutation(cohortId, actor);
    verify(jobs).retryFailed(jobId);
  }

  @Test
  void retryJobReturns200WhenDeadLetterWasCausedByWorkerInterruption() {
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID jobId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    RagIngestionJob interrupted =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, cohortId),
            new RagIngestionJob.Source(
                "cnt-1",
                SourceType.FILE,
                "http://example.com/file.pdf",
                null,
                1,
                null),
            new RagIngestionJob.Progress(
                RagJobState.DEAD_LETTER, 4, null, RagIngestionJobService.WORKER_INTERRUPTED));
    RagIngestionJob retried =
        new RagIngestionJob(
            interrupted.identity(),
            interrupted.source(),
            new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null));
    when(jobs.findById(jobId)).thenReturn(Optional.of(interrupted), Optional.of(retried));
    when(jobs.retryFailed(jobId)).thenReturn(true);
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    ResponseEntity<RagIngestionJobResponse> response = controller.retryJob(jobId);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    verify(jobs).retryFailed(jobId);
  }

  @Test
  void retryJobThrows404WhenJobNotFound() {
    var authorization = mock(RagGatewayAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID jobId = UUID.randomUUID();
    when(jobs.findById(jobId)).thenReturn(Optional.empty());
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            mock(CourseAuthorization.class),
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void retryJobThrows409WhenJobNotFailed() {
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID jobId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, cohortId),
            new RagIngestionJob.Source(
                "cnt-1",
                SourceType.FILE,
                "http://example.com/file.pdf",
                null,
                1,
                null),
            new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
    when(jobs.findById(jobId)).thenReturn(Optional.of(job));
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.CONFLICT);
    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("LLM_RAG_INGESTION_JOB_NOT_RETRYABLE");
              assertThat(e.params()).containsEntry("jobId", jobId.toString()).containsKey("state");
            });
  }

  @Test
  void retryJobThrows409WhenRetryFailedReturnsFalse() {
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID jobId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    RagIngestionJob failedJob =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, cohortId),
            new RagIngestionJob.Source(
                "cnt-1",
                SourceType.FILE,
                "http://example.com/file.pdf",
                null,
                1,
                null),
            new RagIngestionJob.Progress(RagJobState.FAILED, 3, null, "Error"));
    when(jobs.findById(jobId)).thenReturn(Optional.of(failedJob));
    when(jobs.retryFailed(jobId)).thenReturn(false);
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            authorization,
            courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class),
                jobs,
                mock(RagVersionActivationService.class)));

    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.CONFLICT);
    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("LLM_RAG_INGESTION_JOB_NOT_RETRYABLE");
              assertThat(e.params()).containsEntry("jobId", jobId.toString()).containsKey("state");
            });
  }

  @Test
  void documentAndJobScopedEndpointsHideAnotherCohortAsNotFound() {
    var ingestion = mock(RagIngestionService.class);
    var authorization = mock(RagGatewayAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var jobs = mock(RagIngestionJobService.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    UUID docId = UUID.randomUUID();
    RagDocument doc = document(docId);
    when(ingestion.get(docId)).thenReturn(Optional.of(doc));
    UUID jobId = UUID.randomUUID();
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(jobId, doc.courseCohortId()),
            new RagIngestionJob.Source(
                "cnt-1", SourceType.FILE, "http://example.com/file.pdf", null, 1, null),
            new RagIngestionJob.Progress(RagJobState.FAILED, 1, null, "error"));
    when(jobs.findById(jobId)).thenReturn(Optional.of(job));
    var versionActivation = mock(RagVersionActivationService.class);
    // El actor no administra la cohorte del recurso: debe verse como 404, no 403.
    Mockito.doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(courses)
        .requireCourseTeacher(any(UUID.class), ArgumentMatchers.eq(actor));
    Mockito.doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(courses)
        .requireCourseMutation(any(UUID.class), ArgumentMatchers.eq(actor));
    RagController controller =
        new RagController(
            ingestion, mock(RagChatService.class), authorization, courses,
            new RagController.MaterialManagement(
                mock(RagReindexService.class), jobs, versionActivation));

    assertThatThrownBy(() -> controller.getQualityReport(docId))
        .isInstanceOf(RagDocumentNotFoundException.class);
    assertThatThrownBy(() -> controller.activateDocument(docId))
        .isInstanceOf(RagDocumentNotFoundException.class);
    assertThatThrownBy(() -> controller.retryJob(jobId))
        .isInstanceOf(CodedException.class)
        .extracting(e -> LlmErrorCode.statusOf((CodedException) e))
        .isEqualTo(HttpStatus.NOT_FOUND);
    verify(ingestion, never()).getQualityReport(any());
    verify(versionActivation, never()).activate(any(), any(), any());
    verify(jobs, never()).retryFailed(any());
  }

  private RagDocument document(UUID id) {
    return new RagDocument(
        new RagDocument.Identity(id, UUID.randomUUID(), OffsetDateTime.now()),
        new RagDocument.Metadata("doc.pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true));
  }

  private RagDocument sampleDocument() {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now()),
        new RagDocument.Metadata("docker.pdf", 1000, 5, 3, "preview"),
        new RagDocument.Lifecycle(true));
  }

  private RagController controllerWithRealCourseRole(String role, RagIngestionJobService jobs) {
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), eq(actor.delegatedUserId()), eq(actor)))
        .thenReturn(new CourseMembershipPort.Membership(role, "ACTIVE", true, false));
    return new RagController(
        mock(RagIngestionService.class),
        mock(RagChatService.class),
        authorization,
        TestCourseAuthorization.of(memberships, true),
        new RagController.MaterialManagement(
            mock(RagReindexService.class), jobs, mock(RagVersionActivationService.class)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PROFESSOR", "GESTOR", "PROFESSOR_READ_ONLY", "TEACHER"})
  void theRealCoursesTeacherRolesReadTheRagDashboard(String role) {
    RagIngestionJobService jobs = mock(RagIngestionJobService.class);
    RagController controller = controllerWithRealCourseRole(role, jobs);
    UUID cohortId = UUID.randomUUID();

    assertThat(controller.listDocuments(cohortId)).isEmpty();
    assertThat(controller.listJobs(cohortId)).isEmpty();
  }

  @Test
  void aTeacherWithHisOwnSessionManagesTheMaterialOfHisCohortOnly() throws Exception {
    UUID teacher = UUID.randomUUID();
    UUID ownCohort = UUID.randomUUID();
    UUID otherCohort = UUID.randomUUID();
    var token =
        org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
            teacher.toString(), null,
            List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                "ROLE_PROFESSOR")));
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        teacher.toString(), "req-1", "tp-1", java.util.Set.of("PROFESSOR")));
    var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
    context.setAuthentication(token);
    try {
      CourseMembershipPort memberships = mock(CourseMembershipPort.class);
      when(memberships.membership(eq(ownCohort), eq(teacher), any()))
          .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
      when(memberships.membership(eq(otherCohort), eq(teacher), any()))
          .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
      var ingestion = mock(RagIngestionService.class);
      var uploaded = new RagDocument(
          new RagDocument.Identity(UUID.randomUUID(), ownCohort, OffsetDateTime.now()),
          new RagDocument.Metadata("apunte.pdf", 3, 1, 1, "preview"),
          new RagDocument.Lifecycle(true));
      when(ingestion.upload(eq(ownCohort), eq("apunte.pdf"), any(), any(), any()))
          .thenReturn(uploaded);
      var jobs = mock(RagIngestionJobService.class);
      RagController controller =
          new RagController(
              ingestion,
              mock(RagChatService.class),
              new RagGatewayAuthorization("practice-service", "llm.rag.query"),
              TestCourseAuthorization.of(memberships, true),
              new RagController.MaterialManagement(
                  mock(RagReindexService.class), jobs, mock(RagVersionActivationService.class)));

      assertThat(controller.listDocuments(ownCohort)).isEmpty();
      assertThat(controller.listJobs(ownCohort)).isEmpty();
      var created = controller.uploadDocument(
          ownCohort, new MockMultipartFile("file", "apunte.pdf", "application/pdf", new byte[] {1, 2, 3}),
          UUID.randomUUID());
      assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
      // El actor que queda en la ingesta es el docente humano, no un servicio.
      verify(ingestion).upload(
          eq(ownCohort), eq("apunte.pdf"), any(), any(),
          ArgumentMatchers.argThat(a -> a.user() && teacher.equals(a.delegatedUserId())));

      assertThatThrownBy(() -> controller.listDocuments(otherCohort))
          .isInstanceOfSatisfying(CodedException.class,
              ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));
      verify(ingestion, never()).list(otherCohort);

      // El chat no se abre al humano: sigue siendo M2M.
      var chat = new RagController.ChatRequest(ownCohort, teacher, null, "¿qué es Docker?", null);
      assertThatThrownBy(() -> controller.chat(chat, UUID.randomUUID()))
          .isInstanceOfSatisfying(CodedException.class,
              ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.UNAUTHORIZED));
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  /** Corre el filtro real del Gateway con los headers dados y, dentro de su cadena,
   * lista los documentos con las guardas reales (RagGatewayAuthorization + CourseAuthorization).
   * @return el resultado, o la excepción que lanzó la guarda */
  private static Object listThroughTheGatewayFilter(
      ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter filter,
      org.springframework.mock.web.MockHttpServletRequest request,
      RagController controller,
      UUID cohort) throws Exception {
    Object[] outcome = new Object[1];
    try {
      filter.doFilter(request, new org.springframework.mock.web.MockHttpServletResponse(),
          (req, res) -> {
            try {
              outcome[0] = controller.listDocuments(cohort);
            } catch (CodedException failure) {
              outcome[0] = failure;
            }
          });
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
    return outcome[0];
  }

  @Test
  void theRealGatewayFilterChainLetsTheCohortTeacherInAndKeepsServiceAndWorkbenchWorking()
      throws Exception {
    UUID teacher = UUID.randomUUID();
    UUID workbenchUser = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();
    UUID otherCohort = UUID.randomUUID();
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
    for (UUID member : List.of(teacher, workbenchUser)) {
      when(memberships.membership(eq(cohort), eq(member), any()))
          .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    }
    RagController controller =
        new RagController(
            mock(RagIngestionService.class),
            mock(RagChatService.class),
            new RagGatewayAuthorization("practice-service", "llm.rag.query"),
            TestCourseAuthorization.of(memberships, true),
            new RagController.MaterialManagement(
                mock(RagReindexService.class), mock(RagIngestionJobService.class),
                mock(RagVersionActivationService.class)));
    var filter = new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter();

    // Docente humano con su sesión: X-Principal-Type user, X-User-Id y X-User-Roles.
    // Un request nuevo por llamada: OncePerRequestFilter no vuelve a autenticar uno ya filtrado.
    java.util.function.Supplier<org.springframework.mock.web.MockHttpServletRequest> human = () -> {
      var request = new org.springframework.mock.web.MockHttpServletRequest();
      request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
      request.addHeader(IdentityHeaders.USER_ID, teacher.toString());
      request.addHeader(IdentityHeaders.USER_ROLES, "PROFESSOR");
      return request;
    };
    assertThat(listThroughTheGatewayFilter(filter, human.get(), controller, cohort))
        .isEqualTo(List.of());
    assertThat(listThroughTheGatewayFilter(filter, human.get(), controller, otherCohort))
        .isInstanceOfSatisfying(CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));

    // Servicio confiable con scope y docente delegado: la regla M2M de siempre.
    var service = new org.springframework.mock.web.MockHttpServletRequest();
    service.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
    service.addHeader(IdentityHeaders.SERVICE_ID, "practice-service");
    service.addHeader(IdentityHeaders.SERVICE_SCOPES, "llm.rag.query");
    service.addHeader(IdentityHeaders.DELEGATED_USER, teacher.toString());
    assertThat(listThroughTheGatewayFilter(filter, service, controller, cohort)).isEqualTo(List.of());

    // Workbench local sin headers: no trae roles y antes entraba por el bypass M2M.
    org.springframework.test.util.ReflectionTestUtils.setField(filter, "workbench", true);
    org.springframework.test.util.ReflectionTestUtils.setField(
        filter, "workbenchUser", workbenchUser.toString());
    var local = new org.springframework.mock.web.MockHttpServletRequest();
    assertThat(listThroughTheGatewayFilter(filter, local, controller, cohort)).isEqualTo(List.of());
  }

  @Test
  void aStudentOfTheCohortCannotReadTheRagDashboard() {
    RagController controller =
        controllerWithRealCourseRole("STUDENT", mock(RagIngestionJobService.class));
    UUID cohortId = UUID.randomUUID();

    assertThatThrownBy(() -> controller.listDocuments(cohortId))
        .isInstanceOfSatisfying(
            CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));
    assertThatThrownBy(() -> controller.listJobs(cohortId))
        .isInstanceOfSatisfying(
            CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
