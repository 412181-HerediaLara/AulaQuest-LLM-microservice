package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lectura del prompt aprobado de una plantilla institucional. */
class InstitutionalDetailedPromptServiceTest {
  private static final UUID VERSION = UUID.randomUUID();

  private final InstitutionalRubricPort rubrics = mock(InstitutionalRubricPort.class);
  private final InstitutionalDetailedPromptService service = new InstitutionalDetailedPromptService(rubrics);

  @Test
  void itDelegatesToTheInstitutionalTemplates() {
    var view = new InstitutionalRubricPort.PromptView(VERSION, "Evaluá así", null);
    when(rubrics.findPrompt(VERSION)).thenReturn(Optional.of(view));

    assertThat(service.find(VERSION)).contains(view);
    assertThat(service.find(UUID.randomUUID())).isEmpty();
  }
}
