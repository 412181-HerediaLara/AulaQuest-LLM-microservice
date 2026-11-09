package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort.PromptView;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalDetailedPromptService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** El admin lee el prompt de una plantilla institucional. */
class RubricTemplateDetailedPromptControllerTest {
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();

  private final InstitutionalDetailedPromptService service = mock(InstitutionalDetailedPromptService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final RubricTemplateDetailedPromptController controller =
      new RubricTemplateDetailedPromptController(service, auth);

  @Test
  void anApprovedPromptIsReturnedWithItsOriginAndApproval() {
    var approved = new ApprovedDetailedPrompt(VERSION, "Evaluá así", ApprovedDetailedPrompt.EDITED, null,
        new ApprovedDetailedPrompt.Approval(ADMIN, Instant.EPOCH));
    when(service.find(VERSION)).thenReturn(Optional.of(new PromptView(VERSION, "Evaluá así", approved)));

    var response = controller.get(VERSION);

    assertThat(response.detailedPrompt()).isEqualTo("Evaluá así");
    assertThat(response.source()).isEqualTo("APPROVED");
    assertThat(response.origin()).isEqualTo("EDITED");
    assertThat(response.approvedBy()).isEqualTo(ADMIN);
    assertThat(response.approvedAt()).isEqualTo(Instant.EPOCH);
    assertThat(response.rubricVersionId()).isEqualTo(VERSION);
    verify(auth).requirePermittedUserOrTemplateManager();
  }

  @Test
  void aStoredUserPromptIsReturnedWithoutInventingAnApproval() {
    when(service.find(VERSION)).thenReturn(Optional.of(new PromptView(VERSION, "Prompt crudo", null)));

    var response = controller.get(VERSION);

    assertThat(response.detailedPrompt()).isEqualTo("Prompt crudo");
    assertThat(response.source()).isEqualTo("USER_PROMPT");
    assertThat(response.origin()).isNull();
    assertThat(response.approvedBy()).isNull();
    assertThat(response.approvedAt()).isNull();
  }

  @Test
  void aTemplateWithoutAnyPromptIsNotFound() {
    when(service.find(VERSION)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.get(VERSION)).isInstanceOfSatisfying(ResponseStatusException.class,
        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
  }
}
