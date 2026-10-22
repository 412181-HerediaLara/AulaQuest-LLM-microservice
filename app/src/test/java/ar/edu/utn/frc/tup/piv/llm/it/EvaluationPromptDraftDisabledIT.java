package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluationPromptDraftController;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.worker.EvaluatorAuthoringWorker;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** Sin {@code llm.evaluation.detailed-prompt.enabled} no hay endpoint, worker ni cola. */
class EvaluationPromptDraftDisabledIT extends AbstractIntegrationIT {

  @Autowired private ApplicationContext context;

  @Test
  void byDefaultTheAssistantDoesNotExist() throws Exception {
    assertThat(context.getBeansOfType(EvaluationPromptDraftController.class)).isEmpty();
    assertThat(context.getBeansOfType(EvaluatorAuthoringWorker.class)).isEmpty();
    assertThat(context.getBeansOfType(AuthoringJobStore.class)).isEmpty();

    UUID course = UUID.randomUUID();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/evaluation-prompt-drafts"), course).content("{}"))
        .andExpect(status().isNotFound());
  }
}
