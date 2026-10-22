package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import java.lang.reflect.Method;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.servlet.NoHandlerFoundException;

class ApiExceptionHandlerWebErrorsTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @Test
  void anUnknownRouteIsA404RouteNotFound() {
    var problem =
        handler.noHandlerFound(
            new NoHandlerFoundException("GET", "/api/llm/v1/nope", new HttpHeaders()), request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
  }

  @Test
  void anUnsupportedMethodIsA405WithMethodAndAllowed() {
    var problem =
        handler.methodNotAllowed(
            new HttpRequestMethodNotSupportedException("PUT", List.of("GET", "POST")), request);

    assertThat(problem.getStatus()).isEqualTo(405);
    assertThat(problem.getProperties()).containsEntry("code", "METHOD_NOT_ALLOWED");
    @SuppressWarnings("unchecked")
    Map<String, Object> params = (Map<String, Object>) problem.getProperties().get("params");
    assertThat(params).containsEntry("method", "PUT").containsKey("allowed");
  }

  @Test
  void anUnsupportedMediaTypeIsA415() {
    var problem =
        handler.unsupportedMediaType(
            new HttpMediaTypeNotSupportedException("application/xml"), request);

    assertThat(problem.getStatus()).isEqualTo(415);
    assertThat(problem.getProperties()).containsEntry("code", "UNSUPPORTED_MEDIA_TYPE");
  }

  @Test
  void aNotAcceptableRepresentationIsA406() {
    var problem =
        handler.notAcceptable(
            new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON)), request);

    assertThat(problem.getStatus()).isEqualTo(406);
    assertThat(problem.getProperties()).containsEntry("code", "NOT_ACCEPTABLE");
  }

  @Test
  void aMissingQueryParameterIsA400CarryingItsName() {
    var problem =
        handler.missingParameter(
            new MissingServletRequestParameterException("page", "int"), request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties())
        .containsEntry("code", "BAD_REQUEST")
        .containsEntry("error", "validation_error");
    @SuppressWarnings("unchecked")
    Map<String, Object> params = (Map<String, Object>) problem.getProperties().get("params");
    assertThat(params).containsEntry("parameter", "page");
  }

  @Test
  void anAccessDeniedIsA403Forbidden() {
    var problem = handler.accessDenied(new AccessDeniedException("no"), request);

    assertThat(problem.getStatus()).isEqualTo(403);
    assertThat(problem.getProperties()).containsEntry("code", "FORBIDDEN");
  }

  @Test
  void aMissingIdentityIsA401Unauthenticated() {
    var problem =
        handler.unauthenticated(new InsufficientAuthenticationException("no"), request);

    assertThat(problem.getStatus()).isEqualTo(401);
    assertThat(problem.getProperties()).containsEntry("code", "UNAUTHENTICATED");
  }

  @Test
  void beanValidationErrorsBecomeStructuredFieldErrors() throws Exception {
    Method method =
        Dummy.class.getDeclaredMethod("handle", String.class);
    MethodParameter parameter = new MethodParameter(method, 0);
    BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "target");
    binding.addError(new FieldError("target", "email", null, false, new String[] {"NotBlank"},
        null, null));

    var problem =
        handler.validationException(
            new MethodArgumentNotValidException(parameter, binding), request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties()).containsEntry("code", "VALIDATION_ERROR");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> errors =
        (List<Map<String, Object>>) problem.getProperties().get("errors");
    assertThat(errors).hasSize(1);
    assertThat(errors.get(0))
        .containsEntry("field", "email")
        .containsEntry("code", "VALIDATION_REQUIRED");
  }

  @Test
  void generatorViolationsExposeStructuredErrorsAndKeepThePhrases() {
    var exception =
        new InvalidGenerationRequestException(
            List.of("La cantidad de preguntas debe estar entre 1 y 20"),
            List.of(
                new GenerationViolation(
                    "questionCount", "VALIDATION_OUT_OF_RANGE", Map.of("min", 1, "max", 20))));

    var problem = handler.invalidGenerationRequest(exception, request);

    assertThat(problem.getProperties())
        .containsEntry("code", "VALIDATION_ERROR")
        .containsEntry("error", "validation_error");
    assertThat((List<?>) problem.getProperties().get("violations")).hasSize(1);
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> errors =
        (List<Map<String, Object>>) problem.getProperties().get("errors");
    assertThat(errors.get(0))
        .containsEntry("field", "questionCount")
        .containsEntry("code", "VALIDATION_OUT_OF_RANGE")
        .containsEntry("params", Map.of("min", 1, "max", 20));
  }

  /** Objetivo ficticio solo para obtener un {@link MethodParameter}. */
  private static final class Dummy {
    private Dummy() {
    }

    void handle(String email) {
    }
  }
}
