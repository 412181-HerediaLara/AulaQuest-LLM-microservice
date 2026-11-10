package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseModelAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Modelos para calibrar un curso: el que tiene asignado aunque no sea candidato global. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
@Import(TestCourseOwnershipConfiguration.class)
class CourseCalibrationModelsIT extends AbstractIntegrationIT {
  private static final String MODELS = "/api/llm/courses/{course}/calibration-models";

  @Autowired CourseModelAssignmentRepository assignments;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void permissions() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  /** Modelo del curso: habilitado y calibrable, pero sin lugar entre los candidatos globales. */
  private UUID courseModel(UUID course) {
    var encrypted = crypto.encrypt("{}");
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE')",
        credential, "course-model-" + credential, encrypted.value(), encrypted.nonce(), TEACHER);
    UUID model = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', ?, 'provider-managed',"
            + " cast(? as jsonb), 'CANDIDATE')",
        model, credential, FakeProviderAdapter.EVALUATOR_MODEL_ID,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
    ownCourse(course);
    assignments.replace(course, "evaluator", new Assignment(model, List.of(), "PENDING_CALIBRATION"), TEACHER);
    return model;
  }

  @Test
  void theModelOfTheCourseIsListedFirstWithItsSourceEvenIfItIsNotACandidate() throws Exception {
    UUID course = UUID.randomUUID();
    UUID model = courseModel(course);

    mvc.perform(asHumanTeacher(get(MODELS, course), course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.default_deployment_id").value(model.toString()))
        .andExpect(jsonPath("$.items[0].id").value(model.toString()))
        .andExpect(jsonPath("$.items[0].source").value("COURSE_ASSIGNED"))
        .andExpect(jsonPath("$.items[0].candidate_slot").doesNotExist());
  }

  @Test
  void someoneWhoIsNotATeacherOfTheCourseIsForbidden() throws Exception {
    UUID course = UUID.randomUUID();
    courseModel(course);
    UUID other = UUID.randomUUID();

    mvc.perform(asHumanTeacher(get(MODELS, course), other)).andExpect(status().isForbidden());
  }

  @Test
  void launchingWithTheModelOfTheCourseIsAcceptedAndWithAForeignIdIs422() throws Exception {
    UUID course = UUID.randomUUID();
    UUID model = courseModel(course);

    mvc.perform(confirmation(course, model)).andExpect(status().isCreated());
    mvc.perform(confirmation(course, UUID.randomUUID()))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("deployment_id"));
  }

  private MockHttpServletRequestBuilder confirmation(UUID course, UUID model) {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL")
        .put("rubric_name", "Rubrica " + UUID.randomUUID()).put("deployment_id", model.toString());
    body.set("bundle", BundleFixtures.bundle(3));
    return asHumanTeacher(post("/api/llm/courses/" + course + "/rubric-authoring/confirmations"), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString());
  }
}
