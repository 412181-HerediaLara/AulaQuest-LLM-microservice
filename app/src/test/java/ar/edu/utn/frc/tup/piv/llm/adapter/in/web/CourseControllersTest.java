package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** ADR-027 F5/F6: las rutas de curso exigen ser docente del curso (o ADMIN) y pasan el curso. */
class CourseControllersTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ID = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final CallerIdentity WHO = CallerIdentity.ofUser(ACTOR, "req", "tp");

  private final ProviderCredentialService credentials = mock(ProviderCredentialService.class);
  private final ProviderCredentialAdminService admin = mock(ProviderCredentialAdminService.class);
  private final CourseModelAssignmentService assignments = mock(CourseModelAssignmentService.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final CourseProviderCredentialController keys =
      new CourseProviderCredentialController(credentials, admin, authorization, courses, registry,
          mock(ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.class));
  private final CourseModelAssignmentController models =
      new CourseModelAssignmentController(assignments, authorization, courses);

  @BeforeEach
  void setUp() {
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(CallerIdentity.ofUser(ACTOR, "req", "tp"));
    // Decisión del 2026-10-21: cambiar la IA del sistema de un curso es solo de un ADMIN.
    when(courses.requireCourseAiAdmin(eq(COURSE), any())).thenReturn(CallerIdentity.ofUser(ACTOR, "req", "tp"));
  }

  private static ProviderCredentialAdminService.CredentialView view() {
    return new ProviderCredentialAdminService.CredentialView(ID, "gemini", "Gemini del curso", Map.of(), "AIza••••1234",
        "ACTIVE", Instant.parse("2026-10-14T12:00:00Z"), null);
  }

  @Test
  void courseKeysAreCreatedListedAndManagedInsideTheCourse() {
    when(credentials.create(any(), eq(WHO))).thenReturn(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(ID, "gemini", "Gemini del curso"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "AIza••••1234", "p", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), COURSE, null)));
    when(admin.cards(COURSE)).thenReturn(List.of(new ProviderCredentialAdminService.CredentialCard(view(), List.of(), List.of())));
    when(admin.update(eq(COURSE), eq(ID), any(), eq(WHO))).thenReturn(view());
    when(admin.rotate(COURSE, ID, Map.of("apiKey", "AIza-nueva"), WHO)).thenReturn(view());
    when(admin.testConnection(COURSE, ID)).thenReturn(new ProviderCredentialAdminService.ConnectionResult(5, List.of()));
    when(admin.testConnection("gemini", Map.of(), Map.of())).thenReturn(new ProviderCredentialAdminService.ConnectionResult(7, List.of()));
    when(admin.registerModel(COURSE, ID, "text-embedding-004", null))
        .thenReturn(new ProviderCredentialAdminService.RegisteredModel(UUID.randomUUID(), "text-embedding-004", "embedding"));

    var created = keys.create(COURSE, new CourseProviderCredentialController.CreateCourseCredential(
        "gemini", "Gemini del curso", null, Map.of("apiKey", "AIza-ejemplo")));
    assertThat(created.mask()).isEqualTo("AIza••••1234");
    verify(credentials).create(org.mockito.ArgumentMatchers.argThat(c -> COURSE.equals(c.courseCohortId())), eq(WHO));

    assertThat(keys.list(COURSE).items()).hasSize(1);
    assertThat(keys.update(COURSE, ID, new ProviderCredentialAdminController.UpdateCredential("Otro", null)).id()).isEqualTo(ID);
    assertThat(keys.rotate(COURSE, ID, new ProviderCredentialAdminController.RotateSecret(Map.of("apiKey", "AIza-nueva"))).id())
        .isEqualTo(ID);
    assertThat(keys.testExisting(COURSE, ID).latencyMs()).isEqualTo(5);
    assertThat(keys.testNew(COURSE, new ProviderCredentialAdminController.ConnectionTestRequest("gemini", null, null))
        .latencyMs()).isEqualTo(7);
    assertThat(keys.registerModel(COURSE, ID, new ProviderCredentialAdminController.RegisterModel("text-embedding-004", null))
        .kind()).isEqualTo("embedding");
    keys.remove(COURSE, ID);
    keys.removeModel(COURSE, ID);
    verify(admin).remove(COURSE, ID, WHO);
    verify(admin).removeModel(COURSE, ID);
    // Leer pide docente del curso; crear, editar, rotar, probar, registrar y quitar piden escritura.
    verify(courses, org.mockito.Mockito.times(1)).requireCourseManager(eq(COURSE), any());
    verify(courses, org.mockito.Mockito.times(8)).requireCourseAiAdmin(eq(COURSE), any());
  }

  @Test
  void courseModelsAreAssignedInOrderAndResetToGlobal() {
    UUID principal = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    var tutor = new CourseModelAssignmentService.FunctionView(
        ModelFunction.TUTOR, "COURSE", principal, List.of(first, second), "ACTIVE");
    when(assignments.assignChecked(COURSE, ModelFunction.TUTOR, List.of(principal, first, second), ACTOR))
        .thenReturn(new CourseModelAssignmentService.Result(tutor, null));
    when(assignments.reset(COURSE, ModelFunction.TUTOR))
        .thenReturn(new CourseModelAssignmentService.FunctionView(ModelFunction.TUTOR, "GLOBAL", null, List.of(), "ACTIVE"));
    when(assignments.list(COURSE)).thenReturn(List.of(tutor));
    when(assignments.overrides()).thenReturn(List.of(new CourseModelAssignmentService.CourseOverride("TUTOR", COURSE, "ACTIVE")));

    var saved = models.assign(COURSE, "tutor", new CourseModelAssignmentController.AssignmentRequest(principal, List.of(
        new CourseModelAssignmentController.Backup(second, 2), new CourseModelAssignmentController.Backup(first, 1))));

    assertThat(saved.backups()).extracting(CourseModelAssignmentController.Backup::modelDeploymentId)
        .containsExactly(first, second);
    assertThat(models.reset(COURSE, "TUTOR").source()).isEqualTo("GLOBAL");
    assertThat(models.list(COURSE).items()).hasSize(1);
    assertThat(models.overrides().items().getFirst().courseCohortId()).isEqualTo(COURSE);
    verify(courses, org.mockito.Mockito.times(1)).requireCourseManager(eq(COURSE), any());
    verify(courses, org.mockito.Mockito.times(2)).requireCourseAiAdmin(eq(COURSE), any());
    assertThatThrownBy(() -> models.reset(COURSE, "imagenes")).isInstanceOf(CodedException.class)
        .hasMessage("Función desconocida: imagenes").hasCauseInstanceOf(IllegalArgumentException.class)
        .satisfies(error -> assertUnknownFunction(error, "function"));
  }

  @Test
  void repeatedBackupPrioritiesAreAFieldValidationError() {
    var request = new CourseModelAssignmentController.AssignmentRequest(UUID.randomUUID(), List.of(
        new CourseModelAssignmentController.Backup(UUID.randomUUID(), 1),
        new CourseModelAssignmentController.Backup(UUID.randomUUID(), 1)));

    assertThatThrownBy(() -> models.assign(COURSE, "tutor", request))
        .hasMessage("Las prioridades de respaldo no pueden repetirse")
        .satisfies(error -> assertThat(assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY).errors())
            .containsExactly(Map.of("field", "backups", "code", "VALIDATION_DUPLICATE", "params", Map.of())));
  }

  @Test
  void theSetupBodyNamesItsFunctionsFieldWhenAFunctionIsUnknown() {
    assertThatThrownBy(() -> CourseModelAssignmentController.parse("imagenes", "functions"))
        .satisfies(error -> assertUnknownFunction(error, "functions"));
  }

  private static void assertUnknownFunction(Throwable error, String field) {
    var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(coded.errors()).containsExactly(Map.of("field", field, "code", "VALIDATION_INVALID_VALUE",
        "params", Map.of("allowed", List.of("TUTOR", "EVALUATOR", "MODERATOR", "GENERATOR", "AUTHORING", "EMBEDDING",
            "SOCIAL_MODERATION", "OPEN_ANSWER_GRADER", "PRACTICAL_GRADER", "AGENT", "CODE_AGENT",
            "CALIBRATION_COPILOT", "EVALUATOR_B", "EVALUATOR_ARBITER"))));
  }

  @Test
  void socialModerationFunctionsAreNotAssignableToACourse() {
    for (String function : List.of("social_moderation", "SOCIAL_MODERATION_QUEUE", "social_moderation_batch")) {
      assertThatThrownBy(() -> models.reset(COURSE, function))
          .isInstanceOf(CodedException.class).hasMessageContaining("Función desconocida")
          .satisfies(error -> assertUnknownFunction(error, "function"));
    }
    org.mockito.Mockito.verify(assignments, org.mockito.Mockito.never())
        .reset(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void theTeacherSeesTheInstalledProtocolsAndTheVaultStatusOfTheCourse() {
    when(registry.descriptors()).thenReturn(List.of());
    when(admin.status()).thenReturn(new ProviderCredentialAdminService.SecretStoreStatus("VAULT", false));

    assertThat(keys.providers(COURSE).items()).isEmpty();
    var status = keys.status(COURSE);

    assertThat(status.store()).isEqualTo("VAULT");
    assertThat(status.reachable()).isFalse();
    verify(courses, org.mockito.Mockito.times(2)).requireCourseManager(eq(COURSE), any());
    verify(courses, org.mockito.Mockito.never()).requireCourseAiAdmin(any(), any());
  }
}
