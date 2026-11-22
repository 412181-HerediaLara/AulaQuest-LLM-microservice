package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

  private static Optional<Activation> teacherActivation() {
    var model = new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", "teacher-model", "1", "ENABLED"),
        false, UUID.randomUUID(), "Mi key", "ACTIVE", TEACHER);
    return Optional.of(new Activation(TEACHER, COURSE, PersonalKeyUse.AGENT, model, Instant.now()));
  }

  private void activateTeacherKey() {
    when(activations.find(COURSE, PersonalKeyUse.AGENT, null)).thenReturn(teacherActivation());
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

  private void studentAtTheirCap() {
    when(port.find(COURSE)).thenReturn(Optional.of(new NotebookCourseSettingsPort.Stored(
        new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, 3),
            new NotebookInteractionRule.Overrides(20, InteractionPeriod.WEEKLY)), TEACHER, null)));
    activateTeacherKey();
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(BigDecimal.ONE));
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(BigDecimal.TEN);
  }

  @Test
  void aStudentAtTheirCapKeepsTheRulesOfTheCourseInFilesAndInteractions() {
    studentAtTheirCap();
    var outside = service.effective(COURSE);

    // Dentro del chat del alumno que llegó a su tope rigen las mismas reglas.
    var chat = new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT);
    var inside = AiCallScope.with(chat, () -> service.effective(COURSE));

    assertThat(inside).isEqualTo(outside);
    assertThat(inside.teacherKey()).isTrue();
    assertThat(inside.policy().files().maxFiles()).isEqualTo(3);
    assertThat(inside.policy().interactions()).isEqualTo(new NotebookInteractionRule(20, InteractionPeriod.WEEKLY));
  }

  @Test
  void theCheckAndTheChargeOfAStudentAtTheirCapLookAtTheSameWindowOfTheCourse() {
    studentAtTheirCap();
    var usage = mock(InteractionUsagePort.class);
    when(usage.consume(any(), anyInt())).thenReturn(true);
    var allowance = new NotebookInteractionAllowance(service, usage,
        Clock.fixed(Instant.parse("2026-11-19T15:00:00Z"), ZoneOffset.UTC),
        new NotebookInteractionAllowance.Window(ZoneId.of("America/Argentina/Cordoba"), 300));

    // El chequeo previo corre fuera de la llamada; el cobro, dentro del chat.
    allowance.ensureAvailable(COURSE, STUDENT, Lane.COURSE);
    var chat = new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT);
    Slot charged = AiCallScope.with(chat, () -> allowance.consume(COURSE, STUDENT, Lane.COURSE));

    var week = new Slot(COURSE, STUDENT, "WEEKLY", LocalDate.of(2026, 11, 16), Lane.COURSE);
    assertThat(charged).isEqualTo(week);
    verify(usage).used(week);
    verify(usage).consume(week, 20);
  }

  @Test
  void patchChecksTheTeacherKeyUnderTheLockAndSavesNothingWhenItIsNoLongerActive() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    // Activa al pedir; desactivada mientras el pedido esperaba el lock.
    when(activations.find(COURSE, PersonalKeyUse.AGENT, null)).thenReturn(teacherActivation(), Optional.empty());
    var patch = new NotebookSettingsPatch(Field.absent(), Field.of(3), Field.absent(), Field.absent());

    assertThatThrownBy(() -> service.patch(COURSE, patch, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue("answers_with")));

    var order = inOrder(port, activations);
    order.verify(activations).find(COURSE, PersonalKeyUse.AGENT, null);
    order.verify(port).lock(COURSE);
    order.verify(activations).find(COURSE, PersonalKeyUse.AGENT, null);
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void putAlsoChecksTheTeacherKeyUnderTheLockAndSavesNothingWhenItIsNoLongerActive() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    // Activa al pedir; desactivada mientras el pedido esperaba el lock.
    when(activations.find(COURSE, PersonalKeyUse.AGENT, null)).thenReturn(teacherActivation(), Optional.empty());
    var change = new Change(null, 3, null, InteractionPeriod.WEEKLY);

    assertThatThrownBy(() -> service.update(COURSE, change, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue("answers_with")));

    var order = inOrder(port, activations);
    order.verify(activations).find(COURSE, PersonalKeyUse.AGENT, null);
    order.verify(port).lock(COURSE);
    order.verify(activations).find(COURSE, PersonalKeyUse.AGENT, null);
    verify(port, never()).save(any(), any(), any());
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
