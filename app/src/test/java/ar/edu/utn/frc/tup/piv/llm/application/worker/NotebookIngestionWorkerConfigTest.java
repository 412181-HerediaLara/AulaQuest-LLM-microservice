package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The readers record of the notebook worker must exist as a bean, or the worker cannot start. */
class NotebookIngestionWorkerConfigTest {

  /** Context with only the configuration under test. */
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(NotebookIngestionWorkerConfig.class);

  /** The bean is created when the notebook is enabled and carries the registered HTML reader. */
  @Test
  void createsTheReadersWhenTheNotebookIsEnabled() {
    HtmlDocumentExtractionPort html = mock(HtmlDocumentExtractionPort.class);
    runner.withPropertyValues("llm.agent.notebook.enabled=true")
        .withBean(HtmlDocumentExtractionPort.class, () -> html)
        .run(context -> {
          assertThat(context).hasSingleBean(NotebookIngestionWorker.Extractors.class);
          assertThat(context.getBean(NotebookIngestionWorker.Extractors.class).html()).isSameAs(html);
        });
  }

  /** The bean is not created while the notebook is disabled, like the worker that needs it. */
  @Test
  void createsNothingWhenTheNotebookIsDisabled() {
    runner.run(context -> assertThat(context).doesNotHaveBean(NotebookIngestionWorker.Extractors.class));
  }
}
