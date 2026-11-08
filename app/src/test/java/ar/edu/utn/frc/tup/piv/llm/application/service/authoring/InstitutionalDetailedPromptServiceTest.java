package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.time.Instant;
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
    var approved = new ApprovedDetailedPrompt(VERSION, "Evaluá así", ApprovedDetailedPrompt.GENERATED, "v1",
        new ApprovedDetailedPrompt.Approval(null, Instant.EPOCH));
    when(rubrics.findDetailedPrompt(VERSION)).thenReturn(Optional.of(approved));

    assertThat(service.find(VERSION)).contains(approved);
    assertThat(service.find(UUID.randomUUID())).isEmpty();
  }
}
