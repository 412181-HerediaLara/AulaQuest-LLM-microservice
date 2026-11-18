package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.worker.NotebookIngestionWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.NotebookReindexWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

/** La aplicación completa arranca con el cuaderno encendido, como en prod con
 * {@code LLM_NOTEBOOK_ENABLED=true}: los demás IT arman el worker a mano y no
 * lo cubrían, y en prod faltaba el bean de sus lectores. Los workers quedan
 * espaciados para que no corran de fondo. */
@DisplayName("La aplicación arranca con el cuaderno encendido")
@TestPropertySource(properties = {
    "llm.agent.notebook.enabled=true",
    "llm.agent.notebook.worker-delay-ms=3600000",
    "llm.agent.notebook.reindex-delay-ms=3600000"})
class NotebookEnabledContextIT extends AbstractIntegrationIT {

  @Autowired ApplicationContext context;

  @Test
  @DisplayName("con el cuaderno encendido, sus workers y los lectores (incluido HTML) quedan registrados")
  void givenNotebookEnabled_whenTheContextStarts_thenItsWorkersAndReadersAreRegistered() {
    assertThat(context.getBeansOfType(NotebookIngestionWorker.class)).hasSize(1);
    assertThat(context.getBeansOfType(NotebookReindexWorker.class)).hasSize(1);
    assertThat(context.getBean(NotebookIngestionWorker.Extractors.class).html()).isNotNull();
  }
}
