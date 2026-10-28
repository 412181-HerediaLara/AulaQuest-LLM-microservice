package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

class DeferredEvaluationSummaryIT extends AbstractIntegrationIT {
  private static final String SUMMARY_PATH = "/api/llm/courses/%s/deferred-evaluation-summary";

  @MockitoBean
  private SkillAuthorizationPort userAdminOverride;

  @Test
  void returnsOnlyAggregateQueueStatusToActiveTeacherAndRejectsOtherCallers() throws Exception {
    UUID courseId = UUID.randomUUID();
    OffsetDateTime oldest = OffsetDateTime.parse("2026-10-06T10:00:00Z");
    insertDeferred(courseId, "DEFERRED", oldest);
    insertDeferred(courseId, "RETRY_EXHAUSTED", oldest.plusHours(1));
    String path = SUMMARY_PATH.formatted(courseId);

    mvc.perform(asHumanTeacher(get(path), courseId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_count").value(1))
        .andExpect(jsonPath("$.retry_exhausted_count").value(1))
        .andExpect(jsonPath("$.has_retry_exhausted").value(true))
        .andExpect(jsonPath("$.oldest_pending_at").exists())
        .andExpect(jsonPath("$.updated_at").exists())
        .andExpect(jsonPath("$.attempt_id").doesNotExist())
        .andExpect(jsonPath("$.transcript").doesNotExist());

    mvc.perform(asHumanTeacher(get(path), UUID.randomUUID())).andExpect(status().isForbidden());
    mvc.perform(get(path)).andExpect(status().isUnauthorized());
  }

  @Test
  void gatewayAdminIdentityDoesNotDependOnUsersAvailability()
      throws Exception {
    UUID courseId = UUID.randomUUID();
    String path = SUMMARY_PATH.formatted(courseId);
    when(userAdminOverride.holdsSkillAdministration(eq(TEACHER), any()))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Users down"));

    mvc.perform(asHumanAdmin(get(path)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_count").value(0));
    verifyNoInteractions(userAdminOverride);
  }

  private void insertDeferred(UUID courseId, String state, OffsetDateTime createdAt) {
    UUID attemptId = UUID.randomUUID();
    String transcript = "RETRY_EXHAUSTED".equals(state) ? null : "[]";
    jdbc.update(
        "insert into llm.deferred_evaluations (attempt_id, course_cohort_id, learner_id,"
            + " transcript, retry_count, max_retries, state, last_reason, created_at, updated_at, organization_id)"
            + " values (?, ?, ?, ?::jsonb, ?, 5, ?, 'MODEL_UNAVAILABLE', ?, ?,"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid) ",
        attemptId,
        courseId,
        UUID.randomUUID(),
        transcript,
        "RETRY_EXHAUSTED".equals(state) ? 5 : 0,
        state,
        createdAt,
        createdAt);
  }
}
