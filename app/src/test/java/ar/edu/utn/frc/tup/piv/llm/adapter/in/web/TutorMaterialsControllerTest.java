package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMaterials;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import org.springframework.http.MediaType;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TutorMaterialsControllerTest {
  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void listsAndValidatesCohort() throws Exception {
    var materials = mock(TutorMaterials.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    var mvc = MockMvcBuilders.standaloneSetup(new TutorMaterialsController(materials, authorization))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm").build();
    UUID cohort = UUID.randomUUID();
    UUID document = UUID.randomUUID();
    when(materials.list(cohort, null)).thenReturn(List.of(new TutorMaterials.Item(document, "Apunte.pdf")));
    mvc.perform(get("/api/llm/tutor/materials").param("course_cohort_id", cohort.toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(document.toString()))
        .andExpect(jsonPath("$.items[0].name").value("Apunte.pdf"));
    verify(authorization).requireLearner(null);
    mvc.perform(get("/api/llm/tutor/materials")).andExpect(status().isBadRequest());
    mvc.perform(get("/api/llm/tutor/materials").param("course_cohort_id", "invalid"))
        .andExpect(status().isBadRequest());
  }
  @Test
  void rejectsMissingIdentity() throws Exception {
    var materials = mock(TutorMaterials.class);
    var authorization = new TutorGatewayAuthorization("practical-challenge-service", "llm.tutor.interact");
    var mvc = MockMvcBuilders.standaloneSetup(new TutorMaterialsController(materials, authorization))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm").build();
    mvc.perform(get("/api/llm/tutor/materials").param("course_cohort_id", UUID.randomUUID().toString()))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(materials);
  }

  @Test
  void rejectsInvalidDelegatedIdentity() throws Exception {
    var materials = mock(TutorMaterials.class);
    var authorization = new TutorGatewayAuthorization("practical-challenge-service", "llm.tutor.interact");
    var mvc = MockMvcBuilders.standaloneSetup(new TutorMaterialsController(materials, authorization))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .addFilters(new GatewayIdentityFilter()).build();
    mvc.perform(get("/api/llm/tutor/materials").param("course_cohort_id", UUID.randomUUID().toString())
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.tutor.interact").header("X-Delegated-User", "invalid"))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    verifyNoInteractions(materials);
  }

  @Test
  void hidesInternalFailureDetails() throws Exception {
    var materials = mock(TutorMaterials.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    var mvc = MockMvcBuilders.standaloneSetup(new TutorMaterialsController(materials, authorization))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm").build();
    when(materials.list(any(), isNull())).thenThrow(new ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException(
        "UNKNOWN_FAILURE", "sensitive detail"));
    mvc.perform(get("/api/llm/tutor/materials").param("course_cohort_id", UUID.randomUUID().toString()))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sensitive detail"))));
  }

}
