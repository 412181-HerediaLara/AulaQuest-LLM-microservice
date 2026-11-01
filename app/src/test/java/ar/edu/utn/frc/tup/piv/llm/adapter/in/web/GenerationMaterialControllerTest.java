package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationMaterialService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

/** Contrato HTTP del listado de documentos elegibles tal como llega por el Gateway. */
class GenerationMaterialControllerTest {
  private static final String TRUSTED = "admin-service";
  private static final String SCOPE = "llm.generator.manage";

  private final GenerationMaterialService service = mock(GenerationMaterialService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final String url = "/api/llm/v1/courses/" + course + "/generation-material/documents";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var controller =
        new GenerationMaterialController(
            service, new GeneratorGatewayAuthorization(TRUSTED, SCOPE), courses);
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", UUID.randomUUID().toString())
        .header("X-Request-Id", "req-1");
  }

  @Test
  void aTeacherSeesTheDocumentsInSnakeCase() throws Exception {
    var document = new MaterialDocument(UUID.randomUUID(), "apuntes.pdf", 12);
    when(service.list(course)).thenReturn(List.of(document));

    mvc.perform(asTeacher(get(url)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(document.id().toString()))
        .andExpect(jsonPath("$.items[0].name").value("apuntes.pdf"))
        .andExpect(jsonPath("$.items[0].page_count").value(12));
    verify(courses).requireGenerationTeacher(eq(course), any());
  }

  @Test
  void aTeacherLoggedInAsAUserThroughTheGatewayIsAccepted() throws Exception {
    when(service.list(course)).thenReturn(List.of());
    UUID teacher = UUID.randomUUID();

    mvc.perform(
            get(url)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", teacher.toString())
                .header("X-User-Roles", "PROFESSOR")
                .header("X-Organization-Id", UUID.randomUUID().toString()))
        .andExpect(status().isOk());
    verify(courses)
        .requireGenerationTeacher(
            eq(course),
            org.mockito.ArgumentMatchers.argThat(
                actor -> teacher.equals(actor.delegatedUserId())));
  }

  @Test
  void aStudentLoggedInAsAUserIsForbidden() throws Exception {
    mvc.perform(
            get(url)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", UUID.randomUUID().toString())
                .header("X-User-Roles", "STUDENT")
                .header("X-Organization-Id", UUID.randomUUID().toString()))
        .andExpect(status().isForbidden());
  }

  @Test
  void aCourseWithoutDocumentsAnswersAnEmptyList() throws Exception {
    when(service.list(course)).thenReturn(List.of());

    mvc.perform(asTeacher(get(url)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void aNonTeacherIsRejected() throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "no es docente"))
        .when(courses)
        .requireGenerationTeacher(eq(course), any());

    mvc.perform(asTeacher(get(url))).andExpect(status().isForbidden());
  }

  @Test
  void withoutIdentityTheCallIsUnauthorized() throws Exception {
    mvc.perform(get(url)).andExpect(status().isUnauthorized());
  }
}
