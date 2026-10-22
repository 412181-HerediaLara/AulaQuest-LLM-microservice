package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference.InferenceController;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PracticalInferenceWorker;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;

/** Con {@code llm.inference.practical.enabled} apagada (el valor por defecto)
 * no hay endpoint, worker ni repositorio de inferencia. */
class PracticalInferenceDisabledIT extends AbstractIntegrationIT {
  @Autowired private ApplicationContext context;

  @Test
  void withTheFlagOffThereIsNoRouteNorWorker() throws Exception {
    UUID id = UUID.randomUUID();
    mvc.perform(post("/api/llm/v1/courses/" + UUID.randomUUID() + "/inferences")
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "llm.inference.invoke").header("X-Request-Id", "r")
        .header("Idempotency-Key", id.toString()).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isNotFound());

    assertThat(context.getBeanNamesForType(InferenceController.class)).isEmpty();
    assertThat(context.getBeanNamesForType(PracticalInferenceWorker.class)).isEmpty();
  }
}
