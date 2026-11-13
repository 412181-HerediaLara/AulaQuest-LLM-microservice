package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSessionNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

class ApiExceptionHandlerHelpTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @Test
  void invalidPdfIs400() {
    ProblemDetail problem = handler.helpPdfValidation(new HelpPdfValidationException("no es PDF"), request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getDetail()).isEqualTo("no es PDF");
  }

  @Test
  void oversizedPdfIs413() {
    ProblemDetail problem = handler.helpPdfTooLarge(new HelpPdfTooLargeException("excede 10 MB"), request);

    assertThat(problem.getStatus()).isEqualTo(413);
    assertThat(problem.getProperties()).containsEntry("code", "PAYLOAD_TOO_LARGE");
  }

  @Test
  void concurrentUploadIs409() {
    ProblemDetail problem = handler.helpManualConflict(
        new HelpManualConflictException("otra carga en curso", new RuntimeException("uk")), request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("code", "CONFLICT");
  }

  @Test
  void pdfWithoutTheStructureIs422() {
    ProblemDetail problem = handler.helpPdfExtraction(new HelpPdfExtractionException("sin estructura"), request);

    assertThat(problem.getStatus()).isEqualTo(422);
  }

  @Test
  void invalidRouteIs422WithItsOwnCode() {
    ProblemDetail problem = handler.helpInvalidRoute(new HelpInvalidRouteException("ruta inválida"), request);

    assertThat(problem.getStatus()).isEqualTo(422);
    assertThat(problem.getProperties()).containsEntry("code", "LLM_HELP_ROUTE_INVALID");
  }

  @Test
  void missingManualAndForeignSessionAreTheSame404() {
    ProblemDetail manual = handler.helpResourceNotFound(new HelpManualNotFoundException(UUID.randomUUID()), request);
    ProblemDetail session = handler.helpResourceNotFound(new HelpChatSessionNotFoundException("no existe"), request);

    assertThat(manual.getStatus()).isEqualTo(404);
    assertThat(session.getStatus()).isEqualTo(404);
  }

  @Test
  void noPermissionForHelpIs403() {
    ProblemDetail problem = handler.helpAudienceForbidden(new HelpAudienceForbiddenException("sin permiso"), request);

    assertThat(problem.getStatus()).isEqualTo(403);
  }

  @Test
  void aMissingGuideIsA404ProblemDetailWithoutInternals() {
    ProblemDetail problem = handler.helpResourceNotFound(new HelpFeatureNotFoundException("12.99"), request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("Guía de ayuda no encontrada: 12.99");
    assertThat(problem.getProperties()).containsEntry("code", "NOT_FOUND");
  }
}
