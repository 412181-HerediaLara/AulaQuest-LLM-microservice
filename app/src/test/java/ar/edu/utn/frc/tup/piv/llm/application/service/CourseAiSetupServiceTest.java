package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** HU 10109: "Usar en este curso" aplica la key, el modelo y las funciones todo o nada. */
class CourseAiSetupServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID MODEL = UUID.randomUUID();
  private static final VaultSecret SECRET = new VaultSecret("tpi/g03/llm-providers/users/x/y", 1);

  private final ProviderCredentialService credentials = mock(ProviderCredentialService.class);
  private final ProviderCredentialAdminService keys = mock(ProviderCredentialAdminService.class);
  private final CourseModelAssignmentService assignments = mock(CourseModelAssignmentService.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final ProviderCredentialPort stored = mock(ProviderCredentialPort.class);
  private final CourseAiSetupService service =
      new CourseAiSetupService(credentials, keys, assignments, secrets, stored);

  private static ProviderCredentialPort.Credential created() {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(KEY, "fake", "Mía"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "No necesita clave", SECRET.path(), 1),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, TEACHER));
  }

  private static CourseAiSetupService.Request request(UUID credential, CourseAiSetupService.NewKey fresh,
      List<ModelFunction> functions) {
    return new CourseAiSetupService.Request(COURSE, TEACHER, new CourseAiSetupService.KeyChoice(credential, fresh),
        "fake-tutor-valid", null, functions);
  }

  private static CourseModelAssignmentService.FunctionView view(ModelFunction function) {
    return new CourseModelAssignmentService.FunctionView(
        function, "COURSE", MODEL, List.of(), "ACTIVE", new CourseModelAssignmentService.Assigned(TEACHER, Instant.now()));
  }

  private static void assertKeyChoiceInvalid(Throwable error) {
    var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(coded.errors()).containsExactly(
        Map.of("field", "credential_id", "code", "VALIDATION_INVALID_VALUE", "params", Map.of()),
        Map.of("field", "new_credential", "code", "VALIDATION_INVALID_VALUE", "params", Map.of()));
  }

  private static void assertFunctionsRequired(Throwable error) {
    var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(coded.errors()).containsExactly(
        Map.of("field", "functions", "code", "VALIDATION_REQUIRED", "params", Map.of("min", 1)));
  }

  @Test
  void aNewKeyIsSavedAsTheTeachersAndItsModelGoesToEveryFunctionOnce() {
    when(credentials.create(any(), eq(TEACHER))).thenReturn(created());
    when(keys.registerMine(TEACHER, KEY, "fake-tutor-valid", null))
        .thenReturn(new ProviderCredentialAdminService.RegisteredModel(MODEL, "fake-tutor-valid", "chat"));
    when(assignments.assign(eq(COURSE), any(), eq(List.of(MODEL)), eq(TEACHER)))
        .thenAnswer(invocation -> view(invocation.getArgument(1)));

    var result = service.apply(request(null, new CourseAiSetupService.NewKey("fake", "Mía", Map.of(), Map.of()),
        List.of(ModelFunction.TUTOR, ModelFunction.MODERATOR, ModelFunction.TUTOR)));

    assertThat(result.credentialId()).isEqualTo(KEY);
    assertThat(result.functions()).extracting(CourseModelAssignmentService.FunctionView::function)
        .containsExactly(ModelFunction.TUTOR, ModelFunction.MODERATOR);
    verify(credentials).create(org.mockito.ArgumentMatchers.argThat(c ->
        TEACHER.equals(c.ownerUserId()) && c.courseCohortId() == null), eq(TEACHER));
    verify(secrets, never()).destroy(any());
  }

  @Test
  void ifAFunctionIsRejectedTheNewKeyIsDeletedFromTheVault() {
    when(credentials.create(any(), eq(TEACHER))).thenReturn(created());
    when(keys.registerMine(TEACHER, KEY, "fake-tutor-valid", null))
        .thenReturn(new ProviderCredentialAdminService.RegisteredModel(MODEL, "fake-tutor-valid", "chat"));
    when(assignments.assign(COURSE, ModelFunction.EMBEDDING, List.of(MODEL), TEACHER))
        .thenThrow(new IllegalArgumentException("Embeddings solo admite modelos de embeddings"));

    assertThatThrownBy(() -> service.apply(request(null,
        new CourseAiSetupService.NewKey("fake", "Mía", Map.of(), Map.of()), List.of(ModelFunction.EMBEDDING))))
        .hasMessageContaining("embeddings");

    verify(secrets).destroy(SECRET);
  }

  @Test
  void aFailedCompensationDoesNotHideTheOriginalError() {
    when(credentials.create(any(), eq(TEACHER))).thenReturn(created());
    when(keys.registerMine(any(), any(), any(), any())).thenThrow(new IllegalStateException("límite"));
    doThrow(new IllegalStateException("vault caído")).when(secrets).destroy(SECRET);

    assertThatThrownBy(() -> service.apply(request(null,
        new CourseAiSetupService.NewKey("fake", "Mía", Map.of(), Map.of()), List.of(ModelFunction.TUTOR))))
        .hasMessage("límite");
  }

  @Test
  void anExistingKeyIsNeverDeletedWhenSomethingFails() {
    when(keys.registerMine(TEACHER, KEY, "fake-tutor-valid", null)).thenThrow(new IllegalStateException("no es tuya"));

    assertThatThrownBy(() -> service.apply(request(KEY, null, List.of(ModelFunction.TUTOR)))).hasMessage("no es tuya");

    verifyNoInteractions(credentials, secrets);
  }

  @Test
  void theRequestNeedsExactlyOneKeyAModelAndSomeFunction() {
    var fresh = new CourseAiSetupService.NewKey("fake", "Mía", Map.of(), Map.of());

    assertThatThrownBy(() -> service.apply(request(KEY, fresh, List.of(ModelFunction.TUTOR))))
        .hasMessageContaining("no las dos").satisfies(CourseAiSetupServiceTest::assertKeyChoiceInvalid);
    assertThatThrownBy(() -> service.apply(request(null, null, List.of(ModelFunction.TUTOR))))
        .hasMessageContaining("no las dos").satisfies(CourseAiSetupServiceTest::assertKeyChoiceInvalid);
    assertThatThrownBy(() -> service.apply(new CourseAiSetupService.Request(COURSE, TEACHER,
        new CourseAiSetupService.KeyChoice(KEY, null), " ", null, List.of(ModelFunction.TUTOR))))
        .hasMessageContaining("modelo").satisfies(error -> assertFieldRequired(error, "model_id"));
    assertThatThrownBy(() -> service.apply(request(KEY, null, List.of()))).hasMessageContaining("función")
        .satisfies(CourseAiSetupServiceTest::assertFunctionsRequired);
    assertThatThrownBy(() -> service.apply(request(KEY, null, null))).hasMessageContaining("función")
        .satisfies(CourseAiSetupServiceTest::assertFunctionsRequired);
    verifyNoInteractions(credentials, keys, assignments);
  }

  @Test
  void aRetryWithANewKeyIsTheSameRequestOnlyIfItIsTheKeySavedInTheVault() {
    when(stored.get(KEY)).thenReturn(java.util.Optional.of(created()));
    when(secrets.resolve(SECRET)).thenReturn(Map.of("apiKey", "gsk_original"));

    assertThat(service.savedKeyMatches(KEY, TEACHER, Map.of("apiKey", "gsk_original"))).isTrue();
    assertThat(service.savedKeyMatches(KEY, TEACHER, Map.of("apiKey", "gsk_otra"))).isFalse();
    assertThat(service.savedKeyMatches(KEY, TEACHER, Map.of())).isFalse();
    assertThat(service.savedKeyMatches(KEY, TEACHER, null)).isFalse();
    // La key de otro docente nunca se toma como propia.
    assertThat(service.savedKeyMatches(KEY, UUID.randomUUID(), Map.of("apiKey", "gsk_original"))).isFalse();
  }

  @Test
  void aKeyThatNoLongerExistsDoesNotMatch() {
    when(stored.get(KEY)).thenReturn(java.util.Optional.empty());

    assertThat(service.savedKeyMatches(KEY, TEACHER, Map.of())).isFalse();
    verifyNoInteractions(secrets);
  }
}
