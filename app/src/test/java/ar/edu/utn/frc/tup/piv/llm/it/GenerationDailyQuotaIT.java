package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Cupo diario del pedido de generación con el valor estándar (3 por docente y curso-cohorte y por día
 * UTC) contra PostgreSQL real, y el rechazo de un curso ajeno o inexistente (CA4 y CA5).
 */
class GenerationDailyQuotaIT extends AbstractGenerationIT {

  private static final int QUOTA = 3;
  private static final int SECONDS_PER_DAY = 86_400;

  private void acceptTheWholeQuota() throws Exception {
    for (int i = 0; i < QUOTA; i++) {
      accept(UUID.randomUUID());
    }
  }

  @Test
  void theRequestAfterTheQuotaIsRejectedWithWhenToRetryAndCreatesNothing() throws Exception {
    acceptTheWholeQuota();

    var result =
        mvc.perform(create(validBody(), UUID.randomUUID()))
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.error").value("quota_exceeded"))
            .andExpect(jsonPath("$.function").value("generator"))
            .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("3 pedidos")))
            .andExpect(header().exists("Retry-After"))
            .andReturn();

    long retryAfter = Long.parseLong(result.getResponse().getHeader("Retry-After"));
    assertThat(retryAfter).isBetween(1L, (long) SECONDS_PER_DAY);
    assertThat(rows()).isEqualTo(QUOTA);
  }

  @Test
  void aRepeatedRequestIsStillServedWithTheQuotaUsedUp() throws Exception {
    UUID key = UUID.randomUUID();
    String first = accept(key);
    accept(UUID.randomUUID());
    accept(UUID.randomUUID());

    mvc.perform(create(validBody(), key)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(first));

    assertThat(rows()).isEqualTo(QUOTA);
  }

  @Test
  void rejectedRequestsDoNotConsumeQuota() throws Exception {
    for (int i = 0; i < QUOTA + 2; i++) {
      mvc.perform(create(requestBody(UUID.randomUUID()), UUID.randomUUID())).andExpect(status().isBadRequest());
      mvc.perform(create(validBody().replace("THEORY", "OTHER"), UUID.randomUUID()))
          .andExpect(status().isBadRequest());
    }

    acceptTheWholeQuota();

    assertThat(rows()).isEqualTo(QUOTA);
  }

  @Test
  void theQuotaRenewsAtTheNextUtcDay() throws Exception {
    acceptTheWholeQuota();
    jdbc.update(
        "update llm.generation_requests set created_at ="
            + " (date_trunc('day', now() at time zone 'UTC') at time zone 'UTC') - interval '1 hour'");

    accept(UUID.randomUUID());

    assertThat(rows()).isEqualTo(QUOTA + 1);
  }

  @Test
  void theQuotaIsPerTeacher() throws Exception {
    for (int i = 0; i < QUOTA; i++) {
      jdbc.update(
          "insert into llm.generation_requests (course_cohort_id, requested_by, kind, total_questions,"
              + " type_percent, difficulty_percent, documents, seed, idempotency_key, request_hash)"
              + " values (?, ?, 'THEORY', 5, '{}'::jsonb, '{}'::jsonb, '[]'::jsonb, 1, ?, 'h')",
          COHORT,
          UUID.randomUUID(),
          UUID.randomUUID());
    }

    accept(UUID.randomUUID());

    assertThat(rows()).isEqualTo(QUOTA + 1);
  }

  @Test
  void concurrentRequestsCannotExceedTheQuota() throws Exception {
    int attempts = 8;
    List<MockHttpServletRequestBuilder> requests = new ArrayList<>();
    for (int i = 0; i < attempts; i++) {
      requests.add(create(validBody(), UUID.randomUUID()));
    }
    ExecutorService pool = Executors.newFixedThreadPool(attempts);
    try {
      List<Future<Integer>> results = new ArrayList<>();
      for (MockHttpServletRequestBuilder request : requests) {
        Callable<Integer> call = () -> mvc.perform(request).andReturn().getResponse().getStatus();
        results.add(pool.submit(call));
      }
      int accepted = 0;
      int rejected = 0;
      for (Future<Integer> result : results) {
        int code = result.get();
        accepted += code == 202 ? 1 : 0;
        rejected += code == 429 ? 1 : 0;
      }
      assertThat(accepted).isEqualTo(QUOTA);
      assertThat(rejected).isEqualTo(attempts - QUOTA);
    } finally {
      pool.shutdownNow();
    }
    assertThat(rows()).isEqualTo(QUOTA);
  }

  @Test
  void aCourseOfAnotherTeacherAndANonexistentCourseAreRejectedTheSameAndCreateNothing() throws Exception {
    UUID foreign = SampleCourseMaterial.OTHER_COHORT;
    UUID nonexistent = UUID.randomUUID();

    JsonNode first = rejection(foreign);
    JsonNode second = rejection(nonexistent);

    assertThat(first.get("status")).isEqualTo(second.get("status"));
    assertThat(first.get("error")).isEqualTo(second.get("error"));
    assertThat(first.get("detail")).isEqualTo(second.get("detail"));
    assertThat(first.get("status").asInt()).isEqualTo(403);
    assertThat(rows()).isZero();
  }

  @Test
  void consultingAnotherOrNonexistentCourseIsAlsoRejectedTheSame() throws Exception {
    UUID foreign = SampleCourseMaterial.OTHER_COHORT;

    mvc.perform(asTeacher(get("/api/llm/v1/courses/" + foreign + "/generation-requests"), COHORT))
        .andExpect(status().isForbidden());
    mvc.perform(asTeacher(get("/api/llm/v1/courses/" + UUID.randomUUID() + "/generation-requests"), COHORT))
        .andExpect(status().isForbidden());
  }

  // El docente solo está matriculado en COHORT: cualquier otro curso se rechaza igual.
  private JsonNode rejection(UUID course) throws Exception {
    var result =
        mvc.perform(
                asTeacher(post("/api/llm/v1/courses/" + course + "/generation-requests"), COHORT)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(validBody()))
            .andExpect(status().isForbidden())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsString());
  }
}
