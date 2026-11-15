package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImageNotFoundException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HelpStepImageQueryServiceTest {

  private final HelpStepImagePort port = mock(HelpStepImagePort.class);
  private final HelpStepImageQueryService service = new HelpStepImageQueryService(port);
  private final UUID imageId = UUID.randomUUID();
  private final UUID organizationId = UUID.randomUUID();

  @Test
  void returnsTheContentWhenThePortFindsIt() {
    var content = new HelpImageContent(imageId, "image/png", "abc", new byte[] {1});
    when(port.findContent(imageId, HelpAudience.STUDENT, organizationId)).thenReturn(Optional.of(content));

    assertThat(service.content(imageId, HelpAudience.STUDENT, organizationId)).isSameAs(content);
  }

  @Test
  void throwsNotFoundWhenThePortFindsNothing() {
    when(port.findContent(imageId, HelpAudience.PROFESSOR, organizationId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.content(imageId, HelpAudience.PROFESSOR, organizationId))
        .isInstanceOf(HelpStepImageNotFoundException.class);
  }

  @Test
  void returnsTheHashWhenThePortFindsIt() {
    when(port.findSha256(imageId, HelpAudience.STUDENT, organizationId)).thenReturn(Optional.of("abc"));

    assertThat(service.sha256(imageId, HelpAudience.STUDENT, organizationId)).isEqualTo("abc");
  }

  @Test
  void throwsNotFoundWhenThePortFindsNoHash() {
    when(port.findSha256(imageId, HelpAudience.PROFESSOR, organizationId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.sha256(imageId, HelpAudience.PROFESSOR, organizationId))
        .isInstanceOf(HelpStepImageNotFoundException.class);
  }
}
