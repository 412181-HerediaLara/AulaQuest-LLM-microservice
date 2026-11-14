package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualTarget;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HelpManualControllerTest {

  private HelpManualIngestionService ingestionService;
  private HelpManualAdminService adminService;
  private HelpManualController controller;
  private HttpServletRequest request;

  private final UUID userId = UUID.randomUUID();

  // El contexto de seguridad y los atributos de request viven en el hilo: sin limpiarlos, el
  // siguiente test del mismo JVM los hereda (y con ellos una organización ajena).
  @AfterEach
  void clearThreadContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @BeforeEach
  void setUp() {
    ingestionService = mock(HelpManualIngestionService.class);
    adminService = mock(HelpManualAdminService.class);
    controller = new HelpManualController(ingestionService, adminService);
    request = mock(HttpServletRequest.class);
    when(request.getHeader(IdentityHeaders.USER_ID)).thenReturn(userId.toString());

    // Principal humano autenticado (requerido por GatewayUserSupport.requireHumanAccount)
    var token = UsernamePasswordAuthenticationToken.authenticated(
        userId.toString(), null, java.util.List.of());
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        userId.toString(), "req-1", null, java.util.Set.of(), java.util.Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    var mockRequest = new MockHttpServletRequest();
    mockRequest.addHeader("X-User-Id", userId.toString());
    mockRequest.addHeader("X-Request-Id", "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockRequest));
  }

  @Test
  void uploadManualAcceptsTheFileAndIndexesInTheBackground() throws IOException {
    MockMultipartFile file = new MockMultipartFile(
        "file", "manual.pdf", "application/pdf", "%PDF-1.4 sample content".getBytes());

    HelpManual manual = new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 100, 0, 0, file.getBytes(), null, userId, Instant.now(), null, HelpSourceFormat.PDF, null);
    when(ingestionService.submit(any(), eq("manual.pdf"), eq(new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null)), eq(userId)))
        .thenReturn(manual);

    ResponseEntity<HelpManualResponse> response = controller.uploadManual(file, "STUDENT", request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().audience()).isEqualTo("STUDENT");
    assertThat(response.getBody().status()).isEqualTo("INDEXING");
    assertThat(response.getBody().version()).isEqualTo(1);
  }

  @Test
  void uploadManualRejectsEmptyFile() {
    MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

    assertThatThrownBy(() -> controller.uploadManual(emptyFile, "STUDENT", request))
        .isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void listManualsFiltersByAudienceAndStatus() {
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.PROFESSOR, 1,
        HelpManualStatus.ACTIVE, "docentes.pdf", 100, 2, 5, new byte[0], null, userId, Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
    when(adminService.list(HelpAudience.PROFESSOR, HelpManualStatus.ACTIVE, null))
        .thenReturn(List.of(manual));

    ResponseEntity<List<HelpManualResponse>> response = controller.listManuals("PROFESSOR", "ACTIVE");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).hasSize(1);
    assertThat(response.getBody().get(0).audience()).isEqualTo("PROFESSOR");
  }

  @Test
  void previewManualReturnsInlinePdf() {
    UUID manualId = UUID.randomUUID();
    byte[] pdf = "%PDF-1.4 x".getBytes();
    HelpManual manual = new HelpManual(
        manualId, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.ACTIVE, "alumnos.pdf", 10, 1, 1, pdf, null, userId, Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
    when(adminService.getForPreview(manualId)).thenReturn(manual);

    ResponseEntity<byte[]> response = controller.previewManual(manualId);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isEqualTo(pdf);
    assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
    assertThat(response.getHeaders().getContentDisposition().isInline()).isTrue();
    assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("alumnos.pdf");
  }

  @Test
  void previewManualPropagatesNotFound() {
    UUID manualId = UUID.randomUUID();
    when(adminService.getForPreview(manualId))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException(manualId));

    assertThatThrownBy(() -> controller.previewManual(manualId))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException.class);
  }

  @Test
  void retireManualReturnsNoContent() {
    UUID manualId = UUID.randomUUID();

    ResponseEntity<Void> response = controller.retireManual(manualId);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(adminService).remove(manualId);
  }

  @Test
  void uploadWithoutAUserIdentityIsRejectedInsteadOfInventingOne() {
    MockMultipartFile file = new MockMultipartFile("file", "m.pdf", "application/pdf", "%PDF-1.4 x".getBytes());
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated("anonimo", null, java.util.List.of()));

    assertThatThrownBy(() -> controller.uploadManual(file, "STUDENT", mock(HttpServletRequest.class)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }

  @Test
  void anUnknownAudienceOrStatusIsABadRequestNotAServerError() {
    assertThatThrownBy(() -> controller.listManuals("INVALID", null))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException.class)
        .hasMessageContaining("audience");
    assertThatThrownBy(() -> controller.listManuals(null, "XYZ"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException.class)
        .hasMessageContaining("status");
    assertThatThrownBy(() -> controller.uploadManual(
        new MockMultipartFile("file", "m.pdf", "application/pdf", new byte[] {1}), "NOPE", request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException.class);
  }
}
