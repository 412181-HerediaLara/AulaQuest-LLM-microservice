package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualTarget;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HelpManualControllerMarkdownTest {

  private HelpManualIngestionService ingestionService;
  private HelpManualAdminService adminService;
  private HelpManualController controller;
  private final UUID userId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    ingestionService = mock(HelpManualIngestionService.class);
    adminService = mock(HelpManualAdminService.class);
    controller = new HelpManualController(ingestionService, adminService);
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(userId.toString(), "req-1", null, Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    var mockRequest = new MockHttpServletRequest();
    mockRequest.addHeader("X-User-Id", userId.toString());
    mockRequest.addHeader("X-Request-Id", "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockRequest));
  }

  @AfterEach
  void clearThreadContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  private HelpManual manual(HelpSourceFormat format, String name, byte[] bytes, HelpPublishReport report) {
    return new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 3,
        HelpManualStatus.INDEXING, name, 100, 0, 0, bytes, null, userId, Instant.now(), null, format, report);
  }

  @Test
  void uploadingAZipPackageAnswers202WithTheFormatAndTheReport() throws Exception {
    byte[] zip = {'P', 'K', 3, 4, 0, 0};
    HelpPublishReport report = new HelpPublishReport(49, 26, 9, 0, List.of());
    HelpManual accepted = manual(HelpSourceFormat.MARKDOWN, "ManualTESTAlumno.zip", new byte[0], report);
    when(ingestionService.submit(any(), any(), any(), any())).thenReturn(accepted);
    MockMultipartFile file = new MockMultipartFile("file", "ManualTESTAlumno.zip", "application/zip", zip);

    ResponseEntity<HelpManualResponse> response = controller.uploadManual(
        file, "STUDENT", mock(HttpServletRequest.class));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().sourceFormat()).isEqualTo("MARKDOWN");
    assertThat(response.getBody().report().publishedFeatures()).isEqualTo(49);
    assertThat(response.getBody().report().skippedFeatures()).isEqualTo(26);
    assertThat(response.getBody().report().imageCount()).isEqualTo(9);
    verify(ingestionService).submit(eq(zip), eq("ManualTESTAlumno.zip"),
        eq(new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null)), eq(userId));
  }

  @Test
  void uploadingAPdfAnswersPdfWithoutReport() throws Exception {
    HelpManual accepted = manual(HelpSourceFormat.PDF, "m.pdf", new byte[0], null);
    when(ingestionService.submit(any(), any(), any(), any())).thenReturn(accepted);
    MockMultipartFile file = new MockMultipartFile("file", "m.pdf", "application/pdf", "%PDF-1.4".getBytes());

    ResponseEntity<HelpManualResponse> response = controller.uploadManual(
        file, "STUDENT", mock(HttpServletRequest.class));

    assertThat(response.getBody().sourceFormat()).isEqualTo("PDF");
    assertThat(response.getBody().report()).isNull();
  }

  @Test
  void aMarkdownManualIsServedAsMarkdownWithAnMdName() {
    byte[] markdown = "# Manual\n".getBytes(StandardCharsets.UTF_8);
    HelpManual stored = manual(HelpSourceFormat.MARKDOWN, "ManualTESTAlumno.zip", markdown, null);
    when(adminService.getForPreview(stored.id())).thenReturn(stored);

    ResponseEntity<byte[]> response = controller.previewManual(stored.id());

    assertThat(response.getHeaders().getContentType().toString()).isEqualTo("text/markdown;charset=utf-8");
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
        .startsWith("inline").contains("ManualTESTAlumno.md");
    assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(response.getBody()).isEqualTo(markdown);
  }

  @Test
  void aMarkdownNameWithoutExtensionGetsMd() {
    HelpManual stored = manual(HelpSourceFormat.MARKDOWN, "manual", new byte[] {1}, null);
    when(adminService.getForPreview(stored.id())).thenReturn(stored);

    ResponseEntity<byte[]> response = controller.previewManual(stored.id());

    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("manual.md");
  }

  @Test
  void aPdfManualIsStillServedAsPdf() {
    HelpManual stored = manual(HelpSourceFormat.PDF, "m.pdf", "%PDF".getBytes(), null);
    when(adminService.getForPreview(stored.id())).thenReturn(stored);

    ResponseEntity<byte[]> response = controller.previewManual(stored.id());

    assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("m.pdf");
  }
}
