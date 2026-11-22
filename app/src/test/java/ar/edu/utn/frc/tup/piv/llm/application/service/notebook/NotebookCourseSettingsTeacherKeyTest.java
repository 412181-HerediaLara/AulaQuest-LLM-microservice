package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Con la decisión real de la key (sin simular {@code personalFirst}): la
 * configuración del cuaderno se lee fuera de una llamada de IA y aun así ve
 * la key del docente activada para el uso agent en el curso. */
class NotebookCourseSettingsTeacherKeyTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final NotebookCourseBounds BOUNDS = new NotebookCourseBounds(
      new NotebookSettings(true, true, 10, 20 * MB), 10, 24 * MB, 50,
      "DAILY=40,WEEKLY=200,MONTHLY=800", "DAILY=200,WEEKLY=1000,MONTHLY=3000");

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final NotebookCourseSettingsPort port = mock(NotebookCourseSettingsPort.class);
  private final NotebookCourseSettingsService service = new NotebookCourseSettingsService(port,
      NotebookCourseSettingsFixtures.institution(BOUNDS, true), realPolicy(), NotebookCourseSettingsFixtures.UPLOAD_LIMIT);

  private AgentChatPolicy realPolicy() {
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.credentialInCourseOrganization(any(), any())).thenReturn(true);
    return new AgentChatPolicy(mock(FunctionModelAssignmentPort.class),
        new PersonalKeyRouting(activations, organizations), mock(CreditBalanceSettings.class));
  }

  private void activateTeacherKey() {
    var model = new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", "teacher-model", "1", "ENABLED"),
        false, UUID.randomUUID(), "Mi key", "ACTIVE", TEACHER);
    when(activations.find(COURSE, PersonalKeyUse.AGENT, null))
        .thenReturn(Optional.of(new Activation(TEACHER, COURSE, PersonalKeyUse.AGENT, model, Instant.now())));
  }

  @Test
  void withTheTeacherKeyActiveTheCourseAnswersWithItOutsideAnAiCall() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    activateTeacherKey();

    assertThat(AiCallScope.current().courseCohortId()).isNull();
    assertThat(service.view(COURSE).effective().teacherKey()).isTrue();
    assertThat(service.effective(COURSE).teacherKey()).isTrue();
  }

  @Test
  void withoutAnActivationItKeepsAnsweringWithTheInstitutionKey() {
    when(port.find(COURSE)).thenReturn(Optional.empty());

    assertThat(service.view(COURSE).effective().teacherKey()).isFalse();
  }

  @Test
  void insideAnAiCallTheAttributionAlreadyInForceIsKept() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    activateTeacherKey();

    // Una llamada de otro curso no ve la key de este: se respeta su atribución.
    var otherCourse = new AiCallAttribution(AiCallDomain.AGENT, UUID.randomUUID(), null);
    assertThat(AiCallScope.with(otherCourse, () -> service.effective(COURSE).teacherKey())).isFalse();
    var thisCourse = new AiCallAttribution(AiCallDomain.AGENT, COURSE, null);
    assertThat(AiCallScope.with(thisCourse, () -> service.effective(COURSE).teacherKey())).isTrue();
  }
}
