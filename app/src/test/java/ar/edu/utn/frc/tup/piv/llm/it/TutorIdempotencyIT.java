package ar.edu.utn.frc.tup.piv.llm.it;

import static ar.edu.utn.frc.tup.piv.llm.it.TutorRagIT.practiceAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Un pedido rechazado (conversación ajena, conversación cerrada) no debe dejar
 * reservada su Idempotency-Key: el reintento con la misma clave tiene que volver a dar el mismo
 * error, no 409 "la solicitud original sigue en curso". */
class TutorIdempotencyIT extends AbstractIntegrationIT {

  @Test
  void aServiceWithoutTutorScopeGetsTheContractualUnauthorizedResponse() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    ownCourse(cohort);
    String key = UUID.randomUUID().toString();

    mvc.perform(post("/api/llm/tutor/interactions")
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.rag.query")
        .header("X-Organization-Id", ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID.toString())
        .header("X-Delegated-User", learner.toString())
        .header("Idempotency-Key", key)
        .contentType("application/json")
        .content(interaction(cohort, UUID.randomUUID(), learner, null)))
        .andExpect(status().isUnauthorized());

    assertThat(jdbc.queryForObject("select count(*) from llm.idempotency_requests where idempotency_key = ?::uuid",
        Integer.class, key)).isZero();
  }

  @Test
  void aRejectedForeignConversationDoesNotLockTheIdempotencyKey() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID owner = UUID.randomUUID();
    UUID intruder = UUID.randomUUID();
    String convId =
        body(
                mvc.perform(practiceAs(owner, post("/api/llm/tutor/conversations"))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"course_cohort_id\":\""
                            + cohort
                            + "\",\"learner_id\":\""
                            + owner
                            + "\",\"challenge_id\":\""
                            + UUID.randomUUID()
                            + "\",\"titulo\":\"Duda\"}"))
            .andExpect(status().isCreated()))
        .path("id")
        .asText();
    String interaction = interaction(cohort, UUID.randomUUID(), intruder, convId);
    String key = UUID.randomUUID().toString();

    mvc.perform(practiceAs(intruder, post("/api/llm/tutor/interactions")).header("Idempotency-Key", key).content(interaction))
        .andExpect(status().isNotFound());
    mvc.perform(practiceAs(intruder, post("/api/llm/tutor/interactions")).header("Idempotency-Key", key).content(interaction))
        .andExpect(status().isNotFound());

    assertThat(jdbc.queryForObject("select count(*) from llm.idempotency_requests where idempotency_key = ?::uuid",
        Integer.class, key)).isZero();
  }

  @Test
  void aClosedConversationDoesNotLockTheAppendMessageIdempotencyKey() throws Exception {
    UUID learner = UUID.randomUUID();
    String convId =
        body(
                mvc.perform(practiceAs(learner, post("/api/llm/tutor/conversations"))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"course_cohort_id\":\""
                            + UUID.randomUUID()
                            + "\",\"learner_id\":\""
                            + learner
                            + "\",\"challenge_id\":\""
                            + UUID.randomUUID()
                            + "\",\"titulo\":\"Duda\"}"))
            .andExpect(status().isCreated()))
        .path("id")
        .asText();
    jdbc.update("update llm.conversations set estado = 'CERRADA' where id = ?::uuid", convId);
    String key = UUID.randomUUID().toString();
    String message = "{\"contenido\":\"¿Sigo?\"}";

    for (int attempt = 0; attempt < 2; attempt++) {
      var problem = body(mvc.perform(practiceAs(learner, post("/api/llm/tutor/conversations/" + convId + "/messages"))
          .header("Idempotency-Key", key).content(message)).andExpect(status().isConflict()));
      assertThat(problem.path("detail").asText()).contains("cerrada");
    }

    // Reabierta, la misma clave sigue libre y el mensaje se registra.
    jdbc.update("update llm.conversations set estado = 'ABIERTA' where id = ?::uuid", convId);
    mvc.perform(practiceAs(learner, post("/api/llm/tutor/conversations/" + convId + "/messages"))
        .header("Idempotency-Key", key).content(message)).andExpect(status().isCreated());
  }

  private static String interaction(UUID cohort, UUID challengeId, UUID learner, String conversacionId) {
    return "{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"challenge_id\":\"" + challengeId
        + "\",\"course_cohort_id\":\"" + cohort + "\",\"learner_id\":\"" + learner
        + "\",\"message\":\"¿Cómo empiezo?\",\"risk_level\":\"low\""
        + (conversacionId == null ? "" : ",\"conversacion_id\":\"" + conversacionId + "\"") + "}";
  }
}
