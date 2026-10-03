package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.GenerationRequestController;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.GenerationRequestWorker;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** Sin {@code llm.generator.jobs.enabled} no hay endpoint ni trabajo: un pedido no quedaría esperando. */
class GenerationJobsDisabledIT extends AbstractIntegrationIT {

  @Autowired private ApplicationContext context;

  @Test
  void byDefaultThereIsNoEndpointNorWorkerNorQueue() throws Exception {
    assertThat(context.getBeansOfType(GenerationRequestController.class)).isEmpty();
    assertThat(context.getBeansOfType(GenerationRequestService.class)).isEmpty();
    assertThat(context.getBeansOfType(GenerationRequestWorker.class)).isEmpty();
    assertThat(context.getBeansOfType(GenerationRequestStore.class)).isEmpty();

    UUID course = UUID.randomUUID();
    mvc.perform(asTeacher(get("/api/llm/v1/courses/" + course + "/generation-requests"), course))
        .andExpect(status().isNotFound());
  }
}
