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
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

/** Ramas de borde de {@link HelpManualController}: archivo ilegible, sin nombre, filtros vacíos. */
class HelpManualControllerBranchesTest {

  private final UUID userId = UUID.randomUUID();
  private HelpManualIngestionService ingestionService;
  private HelpManualAdminService adminService;
  private HelpManualController controller;
  private HttpServletRequest request;

  @BeforeEach
  void setUp() {
    ingestionService = mock(HelpManualIngestionService.class);
    adminService = mock(HelpManualAdminService.class);
    controller = new HelpManualController(ingestionService, adminService);
    request = mock(HttpServletRequest.class);
    when(request.getHeader(IdentityHeaders.USER_ID)).thenReturn(userId.toString());
    var token = UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of());
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        userId.toString(), "req-1", null, java.util.Set.of(), java.util.Set.of()));
    SecurityContextHolder.getContext().setAuthentication(token);
    var mockRequest = new MockHttpServletRequest();
    mockRequest.addHeader("X-User-Id", userId.toString());
    mockRequest.addHeader("X-Request-Id", "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockRequest));
  }

  @AfterEach
  void cleanContext() {
    SecurityContextHolder.clearContext();
    RequestContextHolder.resetRequestAttributes();
  }

  private HelpManual manual() {
    return new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 10, 0, 0, new byte[] {1}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null);
  }

  @Test
  void aNullFileIsRejected() {
    assertThatThrownBy(() -> controller.uploadManual(null, "STUDENT", request))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("archivo PDF");
  }

  @Test
  void aFileWithoutNameUsesTheDefaultName() throws IOException {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getOriginalFilename()).thenReturn(null);
    when(file.getBytes()).thenReturn(new byte[] {1, 2});
    when(ingestionService.submit(any(), eq("manual.pdf"),
        eq(new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null)), eq(userId)))
        .thenReturn(manual());

    var response = controller.uploadManual(file, "STUDENT", request);

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    verify(ingestionService).submit(eq(new byte[] {1, 2}), eq("manual.pdf"), any(), eq(userId));
  }

  @Test
  void anUnreadableFileBecomesAValidationErrorWithItsCause() throws IOException {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getOriginalFilename()).thenReturn("m.pdf");
    IOException boom = new IOException("disco");
    when(file.getBytes()).thenThrow(boom);

    assertThatThrownBy(() -> controller.uploadManual(file, "STUDENT", request))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasCause(boom);
  }

  @Test
  void aMissingDelegatedIdentityIsRejected() {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated("anonimo", null, java.util.List.of()));

    assertThatThrownBy(() -> controller.uploadManual(file, "STUDENT", request))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }

  @Test
  void blankOrMissingFiltersListEverything() {
    when(adminService.list(null, null, null)).thenReturn(List.of(manual()));

    assertThat(controller.listManuals(null, null).getBody()).hasSize(1);
    assertThat(controller.listManuals("  ", "").getBody()).hasSize(1);
    assertThat(controller.listManuals("", "  ").getBody()).hasSize(1);
  }

  @Test
  void onlyOneFilterIsAppliedWhenTheOtherIsMissing() {
    when(adminService.list(HelpAudience.ADMIN, null, null)).thenReturn(List.of());
    when(adminService.list(null, HelpManualStatus.FAILED, null)).thenReturn(List.of(manual()));

    assertThat(controller.listManuals("ADMIN", null).getBody()).isEmpty();
    assertThat(controller.listManuals(null, "FAILED").getBody()).hasSize(1);
  }
}
