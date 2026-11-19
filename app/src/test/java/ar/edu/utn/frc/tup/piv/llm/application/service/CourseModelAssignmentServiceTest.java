package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** ADR-027 §4: cada curso elige el modelo de Tutor, Moderador, Evaluador y Embeddings. */
class CourseModelAssignmentServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final CourseModelAssignmentPort courses = mock(CourseModelAssignmentPort.class);
  private final ModelCandidateChainPort global = mock(ModelCandidateChainPort.class);
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort providers =
      key -> !"desinstalado".equals(key);
  private final CourseModelAssignmentService service = new CourseModelAssignmentService(courses, global, providers);

  private static Candidate chat(UUID id, UUID credential, UUID course) {
    return new Candidate(id, true, credential, course, "chat", "fake");
  }

  @Test
  void theTutorTakesAGlobalPrincipalAndABackupFromTheCourseKey() {
    UUID groq = UUID.randomUUID();
    UUID ownKey = UUID.randomUUID();
    when(courses.candidates(List.of(groq, ownKey))).thenReturn(List.of(
        chat(groq, UUID.randomUUID(), null), chat(ownKey, UUID.randomUUID(), COURSE)));

    var view = service.assign(COURSE, ModelFunction.TUTOR, List.of(groq, ownKey), ACTOR);

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.backups()).containsExactly(ownKey);
    verify(courses).replace(COURSE, "tutor", new Assignment(groq, List.of(ownKey), "ACTIVE"), ACTOR);
  }

  // Decisión del 2026-10-21: ninguna función del curso usa una key personal, ni
  // la del propio docente ni la de otro; la suya se activa en /personal-keys.
  @Test
  void noCourseFunctionAcceptsAPersonalKeyNotEvenTheTeachersOwn() {
    UUID mine = UUID.randomUUID();
    UUID theirs = UUID.randomUUID();
    UUID platform = UUID.randomUUID();
    when(courses.candidates(List.of(mine))).thenReturn(List.of(
        new Candidate(mine, true, new CourseModelAssignmentPort.CandidateKey(UUID.randomUUID(), null, ACTOR), "chat",
            "fake")));
    when(courses.candidates(List.of(theirs))).thenReturn(List.of(
        new Candidate(theirs, true, new CourseModelAssignmentPort.CandidateKey(UUID.randomUUID(), null,
            UUID.randomUUID()), "chat", "fake")));
    when(courses.candidates(List.of(platform))).thenReturn(List.of(
        new Candidate(platform, true, UUID.randomUUID(), null, "chat", "fake")));

    for (ModelFunction function : List.of(ModelFunction.TUTOR, ModelFunction.MODERATOR, ModelFunction.EVALUATOR)) {
      assertThatThrownBy(() -> service.assign(COURSE, function, List.of(mine), ACTOR))
          .hasMessageContaining("IA de la plataforma");
      assertThatThrownBy(() -> service.assign(COURSE, function, List.of(theirs), ACTOR))
          .hasMessageContaining("IA de la plataforma");
    }
    var view = service.assign(COURSE, ModelFunction.MODERATOR, List.of(platform), ACTOR);

    assertThat(view.assignedBy()).isEqualTo(ACTOR);
    assertThat(view.assignedAt()).isNotNull();
  }

  @Test
  void goingBackToTheGlobalEvaluatorAsksToRecalibrateTheCourse() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    UUID globalEvaluator = UUID.randomUUID();
    when(global.loadRuntime(any())).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.EVALUATOR, true, List.of(new ModelCandidateChainPort.ModelCandidate(0,
            new ModelDeploymentSummary(globalEvaluator, "fake", "fake-evaluator", "1", "ENABLED"), UUID.randomUUID()))));
    when(courses.delete(COURSE, "evaluator")).thenReturn(true);
    when(courses.delete(COURSE, "moderator")).thenReturn(true);

    withTrigger.reset(COURSE, ModelFunction.EVALUATOR);
    withTrigger.reset(COURSE, ModelFunction.MODERATOR);

    verify(recalibration).enqueueForCourseModelChange(COURSE, globalEvaluator);
    org.mockito.Mockito.verifyNoMoreInteractions(recalibration);
  }

  @Test
  void aGlobalFunctionWithoutAssignmentIsReportedAsUnassignedNotAsAnOutage() {
    UUID tutor = UUID.randomUUID();
    when(global.loadRuntime(any())).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.MODERATOR, true, List.of(new ModelCandidateChainPort.ModelCandidate(0,
            new ModelDeploymentSummary(tutor, "fake", "fake-moderator", "1", "ENABLED"), UUID.randomUUID()))));
    when(global.loadRuntime(ModelFunction.TUTOR))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.TUTOR));

    var view = service.list(COURSE).stream()
        .filter(candidate -> candidate.function() == ModelFunction.TUTOR).findFirst().orElseThrow();

    assertThat(view.source()).isEqualTo("GLOBAL");
    assertThat(view.principal()).isNull();
    assertThat(view.backups()).isEmpty();
  }

  @Test
  void aCourseThatHadNoEvaluatorOfItsOwnHasNothingToRecalibrate() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    when(global.loadRuntime(any())).thenThrow(new IllegalStateException("La función no tiene modelo asignado"));
    when(courses.delete(COURSE, "evaluator")).thenReturn(false);

    withTrigger.reset(COURSE, ModelFunction.EVALUATOR);

    verifyNoInteractions(recalibration);
  }

  @Test
  void theEvaluatorWaitsForTheCourseCalibration() {
    UUID model = UUID.randomUUID();
    when(courses.candidates(List.of(model))).thenReturn(List.of(chat(model, UUID.randomUUID(), null)));

    var view = service.assign(COURSE, ModelFunction.EVALUATOR, List.of(model), ACTOR);

    assertThat(view.activationState()).isEqualTo("PENDING_CALIBRATION");
  }

  @Test
  void thePracticalGraderRulesRightAwayWithoutBackups() {
    UUID model = UUID.randomUUID();
    when(courses.candidates(List.of(model))).thenReturn(List.of(chat(model, UUID.randomUUID(), null)));

    var view = service.assign(COURSE, ModelFunction.PRACTICAL_GRADER, List.of(model), ACTOR);

    assertThat(view.activationState()).isEqualTo("ACTIVE");
    verify(courses).replace(COURSE, "practical_grader", new Assignment(model, List.of(), "ACTIVE"), ACTOR);
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.PRACTICAL_GRADER,
        List.of(model, UUID.randomUUID()), ACTOR)).hasMessageContaining("Solo el tutor admite respaldos");
  }

  // D6 (registro 2026-10-23): el corrector no se calibra acá, así que rige apenas se asigna.
  @Test
  void theOpenAnswerGraderRulesRightAwayWithoutBackups() {
    UUID model = UUID.randomUUID();
    when(courses.candidates(List.of(model))).thenReturn(List.of(chat(model, UUID.randomUUID(), null)));

    var view = service.assign(COURSE, ModelFunction.OPEN_ANSWER_GRADER, List.of(model), ACTOR);

    assertThat(view.activationState()).isEqualTo("ACTIVE");
    verify(courses).replace(COURSE, "open_answer_grader", new Assignment(model, List.of(), "ACTIVE"), ACTOR);
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.OPEN_ANSWER_GRADER,
        List.of(model, UUID.randomUUID()), ACTOR)).hasMessageContaining("Solo el tutor admite respaldos");
  }

  @Test
  void theAuthoringCopilotRunsRightAwayWithoutBackups() {
    UUID model = UUID.randomUUID();
    when(courses.candidates(List.of(model))).thenReturn(List.of(chat(model, UUID.randomUUID(), null)));

    var view = service.assign(COURSE, ModelFunction.AUTHORING, List.of(model), ACTOR);

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.activationState()).isEqualTo("ACTIVE");
    verify(courses).replace(COURSE, "authoring", new Assignment(model, List.of(), "ACTIVE"), ACTOR);
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.AUTHORING,
        List.of(model, UUID.randomUUID()), ACTOR)).hasMessageContaining("Solo el tutor admite respaldos");
  }

  @Test
  void theAuthoringCopilotOnlyAcceptsAPlatformChatModelOfTheCourse() {
    UUID model = UUID.randomUUID();
    UUID credential = UUID.randomUUID();
    when(courses.candidates(List.of(model)))
        .thenReturn(List.of(new Candidate(model, true, credential, null, "embedding", "fake")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.AUTHORING, List.of(model), ACTOR))
        .hasMessageContaining("modelo de chat")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH", HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("function", "AUTHORING", "expectedKind", "chat")));

    when(courses.candidates(List.of(model)))
        .thenReturn(List.of(new Candidate(model, true,
            new CourseModelAssignmentPort.CandidateKey(credential, null, ACTOR), "chat", "fake")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.AUTHORING, List.of(model), ACTOR))
        .hasMessageContaining("IA de la plataforma");

    when(courses.candidates(List.of(model))).thenReturn(List.of(chat(model, credential, UUID.randomUUID())));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.AUTHORING, List.of(model), ACTOR))
        .hasMessageContaining("de otro curso")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE", HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("deploymentId", model)));
  }

  @Test
  void goingBackToTheGlobalAuthoringDoesNotRecalibrate() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    when(global.loadRuntime(any())).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.AUTHORING, true, List.of(candidate(0, UUID.randomUUID()))));
    when(courses.delete(COURSE, "authoring")).thenReturn(true);

    assertThat(withTrigger.reset(COURSE, ModelFunction.AUTHORING).source()).isEqualTo("GLOBAL");

    verifyNoInteractions(recalibration);
  }

  @Test
  void goingBackToTheGlobalPracticalGraderDoesNotRecalibrate() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    when(global.loadRuntime(any())).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.PRACTICAL_GRADER, true, List.of(candidate(0, UUID.randomUUID()))));
    when(courses.delete(COURSE, "practical_grader")).thenReturn(true);

    assertThat(withTrigger.reset(COURSE, ModelFunction.PRACTICAL_GRADER).source()).isEqualTo("GLOBAL");

    verifyNoInteractions(recalibration);
  }

  // Cambiar o sacar el modelo del corrector no toca la calibración del evaluador del tutor.
  @Test
  void goingBackToTheGlobalOpenAnswerGraderDoesNotRecalibrate() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    when(global.loadRuntime(any())).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.OPEN_ANSWER_GRADER, true, List.of(candidate(0, UUID.randomUUID()))));
    when(courses.delete(COURSE, "open_answer_grader")).thenReturn(true);

    assertThat(withTrigger.reset(COURSE, ModelFunction.OPEN_ANSWER_GRADER).source()).isEqualTo("GLOBAL");

    verifyNoInteractions(recalibration);
  }

  @Test
  void rejectsWhatTheScreenDoesNotAllow() {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    UUID credential = UUID.randomUUID();

    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.MODERATOR, List.of(a, b), ACTOR))
.hasMessageContaining("Solo el tutor admite respaldos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_FUNCTION_NOT_SUPPORTED", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "MODERATOR")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.SOCIAL_MODERATION, List.of(a), ACTOR))
.hasMessageContaining("no se puede personalizar")
        .satisfies(error -> assertCoded(error, "LLM_FUNCTION_NOT_CUSTOMIZABLE", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "SOCIAL_MODERATION")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(a, b, UUID.randomUUID(), a), ACTOR))
.hasMessageContaining("hasta 2 respaldos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("max", 2)));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(a, a), ACTOR))
.hasMessageContaining("modelos distintos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_DUPLICATE", HttpStatus.UNPROCESSABLE_ENTITY));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(), ACTOR))
        .hasMessageContaining("principal")
        .satisfies(error -> assertFieldRequired(error, "principal_model_deployment_id"));
    var nullPrincipal = new ArrayList<UUID>();
    nullPrincipal.add(null);
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, nullPrincipal, ACTOR))
        .hasMessageContaining("principal")
        .satisfies(error -> assertFieldRequired(error, "principal_model_deployment_id"));

    when(courses.candidates(List.of(a, b))).thenReturn(List.of(chat(a, credential, null), chat(b, credential, null)));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(a, b), ACTOR))
.hasMessageContaining("providers distintos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_PROVIDERS_NOT_DISTINCT", HttpStatus.UNPROCESSABLE_ENTITY));

    when(courses.candidates(List.of(a))).thenReturn(List.of(chat(a, credential, UUID.randomUUID())));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.MODERATOR, List.of(a), ACTOR))
.hasMessageContaining("de otro curso")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", a)));

    when(courses.candidates(List.of(a))).thenReturn(List.of(new Candidate(a, false, credential, null, "chat", "fake")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.MODERATOR, List.of(a), ACTOR))
.hasMessageContaining("no está habilitado")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_DISABLED", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", a)));

    when(courses.candidates(List.of(a))).thenReturn(List.of(chat(a, credential, null)));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.EMBEDDING, List.of(a), ACTOR))
.hasMessageContaining("solo admite modelos de embeddings")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EMBEDDING", "expectedKind", "embedding")));

    when(courses.candidates(List.of(a))).thenReturn(List.of(new Candidate(a, true, credential, null, "embedding", "fake")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(a), ACTOR))
.hasMessageContaining("modelo de chat")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));

    when(courses.candidates(List.of(a))).thenReturn(List.of(new Candidate(a, true, credential, null, "moderation", "fake")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.MODERATOR, List.of(a), ACTOR))
        .hasMessageContaining("modelo de chat");

    when(courses.candidates(List.of(a))).thenReturn(List.of());
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.TUTOR, List.of(a), ACTOR))
.hasMessageContaining("no existe")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_NOT_FOUND", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", a)));

    // HU 10113: las mismas reglas que la asignación global; un proveedor desinstalado no se elige.
    when(courses.candidates(List.of(a)))
        .thenReturn(List.of(new Candidate(a, true, credential, null, "chat", "desinstalado")));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.MODERATOR, List.of(a), ACTOR))
.hasMessageContaining("no está instalado")
        .satisfies(error -> assertCoded(error, "LLM_PROVIDER_NOT_INSTALLED", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("providerKey", "desinstalado")));

    verify(courses, never()).replace(any(), any(), any(), any());
  }

  @Test
  void listingShowsWhatTheCourseOverridesAndWhatItInherits() {
    UUID own = UUID.randomUUID();
    UUID globalTutor = UUID.randomUUID();
    UUID globalBackup = UUID.randomUUID();
    when(courses.find(COURSE, "moderator")).thenReturn(Optional.of(new Assignment(own, List.of(), "ACTIVE")));
    when(courses.find(eq(COURSE), eq("tutor"))).thenReturn(Optional.empty());
    when(global.loadRuntime(ModelFunction.TUTOR)).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.TUTOR, true, List.of(candidate(0, globalTutor), candidate(1, globalBackup))));
    when(global.loadRuntime(ModelFunction.EVALUATOR)).thenThrow(new IllegalStateException("sin modelo"));
    when(global.loadRuntime(ModelFunction.EMBEDDING))
        .thenThrow(new org.springframework.dao.InvalidDataAccessApiUsageException("sin modelo"));
    when(global.loadRuntime(ModelFunction.PRACTICAL_GRADER)).thenThrow(new IllegalStateException("sin modelo"));
    when(global.loadRuntime(ModelFunction.AUTHORING)).thenThrow(new IllegalStateException("sin modelo"));
    when(global.loadRuntime(ModelFunction.OPEN_ANSWER_GRADER)).thenThrow(new IllegalStateException("sin modelo"));

    var views = service.list(COURSE);

    assertThat(views).extracting(CourseModelAssignmentService.FunctionView::function).containsExactly(
        ModelFunction.TUTOR, ModelFunction.MODERATOR, ModelFunction.EVALUATOR, ModelFunction.EMBEDDING,
        ModelFunction.PRACTICAL_GRADER, ModelFunction.AUTHORING, ModelFunction.OPEN_ANSWER_GRADER,
        ModelFunction.GENERATOR, ModelFunction.AGENT, ModelFunction.CODE_AGENT,
        ModelFunction.CALIBRATION_COPILOT, ModelFunction.EVALUATOR_B, ModelFunction.EVALUATOR_ARBITER);
    assertThat(views.get(0).source()).isEqualTo("GLOBAL");
    assertThat(views.get(0).backups()).containsExactly(globalBackup);
    assertThat(views.get(1).source()).isEqualTo("COURSE");
    assertThat(views.get(1).principal()).isEqualTo(own);
    assertThat(views.get(2).principal()).isNull();
  }

  @Test
  void aGlobalModelThatCannotAnswerIsTreatedAsUnassignedWhenResetting() {
    var recalibration = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler
        .RecalibrationTrigger.class);
    var withTrigger = new CourseModelAssignmentService(courses, global, providers, recalibration);
    when(global.loadRuntime(any()))
        .thenThrow(new ModelUnavailableException("El deployment resuelto no está disponible"));
    when(courses.delete(COURSE, "evaluator")).thenReturn(false);

    withTrigger.reset(COURSE, ModelFunction.EVALUATOR);

    verifyNoInteractions(recalibration);
  }

  @Test
  void resettingGoesBackToTheGlobalAndOverridesFeedTheAdminIndicator() {
    when(global.loadRuntime(ModelFunction.TUTOR)).thenThrow(new IllegalStateException("sin modelo"));
    when(courses.overrides()).thenReturn(List.of(
        new CourseModelAssignmentPort.CourseOverride("TUTOR", COURSE, "ACTIVE")));

    assertThat(service.reset(COURSE, ModelFunction.TUTOR).source()).isEqualTo("GLOBAL");
    verify(courses).delete(COURSE, "tutor");
    assertThat(service.overrides()).containsExactly(
        new CourseModelAssignmentService.CourseOverride("TUTOR", COURSE, "ACTIVE"));
    verify(courses, never()).candidates(anyList());
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(int priority, UUID id) {
    return new ModelCandidateChainPort.ModelCandidate(priority,
        new ModelDeploymentSummary(id, "openai-compatible", "m", "1", "ENABLED"), UUID.randomUUID());
  }
}
