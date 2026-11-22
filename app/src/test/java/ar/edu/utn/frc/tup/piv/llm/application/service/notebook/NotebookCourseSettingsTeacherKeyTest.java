package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import java.math.BigDecimal;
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
  private static final UUID STUDENT = UUID.randomUUID();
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
  void insideACallOfAnotherCourseOrDomainItStillSeesTheKeyOfThisCourse() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    activateTeacherKey();

    var otherCourse = new AiCallAttribution(AiCallDomain.AGENT, UUID.randomUUID(), null);
    assertThat(AiCallScope.with(otherCourse, () -> service.effective(COURSE).teacherKey())).isTrue();
    var rag = new AiCallAttribution(AiCallDomain.RAG, COURSE, null);
    assertThat(AiCallScope.with(rag, () -> service.effective(COURSE).teacherKey())).isTrue();
    var thisCourse = new AiCallAttribution(AiCallDomain.AGENT, COURSE, null);
    assertThat(AiCallScope.with(thisCourse, () -> service.effective(COURSE).teacherKey())).isTrue();
  }

  @Test
  void aStudentAtTheirCapGetsTheInstitutionWindowBeforeAndWhileBeingCharged() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    activateTeacherKey();
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(BigDecimal.ONE));
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(BigDecimal.TEN);

    // El chequeo previo corre fuera de la llamada y el cobro dentro: los dos
    // miran la ventana de la institución para ese alumno.
    assertThat(service.effective(COURSE, STUDENT).teacherKey()).isFalse();
    var charge = new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT);
    assertThat(AiCallScope.with(charge, () -> service.effective(COURSE, STUDENT).teacherKey())).isFalse();
    assertThat(service.effective(COURSE).teacherKey()).isTrue();
  }

  @Test
  void withTheFunctionCutTheCourseKeepsTheInstitutionAndTheEditSaysWhy() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    // La política (OFF, o solo key del docente sin una activa) corta la función.
    var cutPolicy = mock(AgentChatPolicy.class);
    when(cutPolicy.personalFirst(COURSE)).thenThrow(FunctionUnavailableException.teacherKeyFailed());
    var cut = new NotebookCourseSettingsService(port, NotebookCourseSettingsFixtures.institution(BOUNDS, true),
        cutPolicy, NotebookCourseSettingsFixtures.UPLOAD_LIMIT);

    assertThat(cut.effective(COURSE).teacherKey()).isFalse();
    assertThat(cut.view(COURSE).effective().teacherKey()).isFalse();
    assertThatThrownBy(() -> cut.update(COURSE, new Change(null, 3, null, InteractionPeriod.WEEKLY), TEACHER))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue("answers_with"));
          assertThat(e.getMessage()).contains("cortado");
        });
  }

  @Test
  void withTheTeacherKeyActiveTheTeacherSavesOutsideAnAiCall() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    when(port.save(any(), any(), any())).thenAnswer(call -> new NotebookCourseSettingsPort.Stored(
        call.getArgument(1), TEACHER, null));
    activateTeacherKey();

    var view = service.update(COURSE, new Change(null, 3, null, InteractionPeriod.WEEKLY), TEACHER);

    assertThat(view.effective().teacherKey()).isTrue();
    assertThat(view.effective().policy().files().maxFiles()).isEqualTo(3);
  }
}
