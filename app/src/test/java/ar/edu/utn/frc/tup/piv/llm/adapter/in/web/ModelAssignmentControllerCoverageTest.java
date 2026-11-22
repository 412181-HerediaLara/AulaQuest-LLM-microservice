package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ModelAssignmentControllerCoverageTest {
  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void legacyGetKeepsItsJsonModelAssignmentShape() {
    var assignments = mock(ModelAssignmentService.class);
    UUID deploymentId = UUID.randomUUID();
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(java.util.Optional.of(chain(deploymentId)));
    authenticate();

    assertThat(controller(assignments).get("TUTOR").modelDeploymentId()).isEqualTo(deploymentId);
  }

  @Test
  void candidatesRejectsKnownNonTutorBeforeReadingDatabase() {
    authenticate();
    assertThatThrownBy(() -> controller(mock(ModelAssignmentService.class)).candidates("evaluator"))
        .isInstanceOf(CodedException.class).hasMessageContaining("no está disponible para esta función")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_FUNCTION_NOT_SUPPORTED",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EVALUATOR")));
  }

  @Test
  void putWithoutADeploymentIdIsAnUnprocessableValidationErrorOnTheWireField() {
    var assignments = mock(ModelAssignmentService.class);
    authenticate();

    assertThatThrownBy(() -> controller(assignments).put(
            "TUTOR", new ModelAssignmentController.Assignment(null), UUID.randomUUID()))
        .hasMessage("modelDeploymentId es obligatorio")
        .satisfies(error -> assertFieldRequired(error, "model_deployment_id"));
    org.mockito.Mockito.verifyNoInteractions(assignments);
  }

  @Test
  void theModerationQueueAndBatchAreNotAssignableAndNeverReachTheDatabase() {
    var assignments = mock(ModelAssignmentService.class);
    authenticate();

    for (String function : List.of("SOCIAL_MODERATION_QUEUE", "social_moderation_batch")) {
      assertThatThrownBy(() -> controller(assignments).get(function))
          .isInstanceOf(CodedException.class).hasMessageContaining("Función desconocida")
          .satisfies(error -> assertUnknownFunction(error, "function"));
    }
    org.mockito.Mockito.verifyNoInteractions(assignments);
  }

  @Test
  void socialModerationHasAPrincipalAndABackupLikeTheTutor() {
    var assignments = mock(ModelAssignmentService.class);
    UUID safeguard = UUID.randomUUID();
    UUID omni = UUID.randomUUID();
    when(assignments.load(ModelFunction.SOCIAL_MODERATION)).thenReturn(java.util.Optional.of(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.SOCIAL_MODERATION, true, List.of(
            new ModelCandidateChainPort.ModelCandidate(0, new ModelDeploymentSummary(
                safeguard, "openai-compatible", "openai/gpt-oss-safeguard-20b", null, "ENABLED"), UUID.randomUUID()),
            new ModelCandidateChainPort.ModelCandidate(1, new ModelDeploymentSummary(
                omni, "openai-compatible", "omni-moderation-latest", null, "ENABLED"), UUID.randomUUID())))));
    when(assignments.replaceCandidates(org.mockito.ArgumentMatchers.eq(ModelFunction.SOCIAL_MODERATION),
        org.mockito.ArgumentMatchers.eq(safeguard), org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.any(CallerIdentity.class))).thenReturn(
            new ModelAssignmentService.CandidateConfiguration(ModelFunction.SOCIAL_MODERATION, true, safeguard,
                List.of(new ModelAssignmentService.Backup(omni, 1))));
    authenticate();

    var read = controller(assignments).candidates("social_moderation");
    var written = controller(assignments).putCandidates("social_moderation",
        new ModelAssignmentController.CandidatePutRequest(safeguard,
            List.of(new ModelAssignmentController.BackupEntry(omni, 1))), UUID.randomUUID());

    assertThat(read.function()).isEqualTo("SOCIAL_MODERATION");
    assertThat(read.principalModelDeploymentId()).isEqualTo(safeguard);
    assertThat(read.backups()).containsExactly(new ModelAssignmentController.BackupEntry(omni, 1));
    assertThat(written.function()).isEqualTo("SOCIAL_MODERATION");
    assertThat(written.backups()).containsExactly(new ModelAssignmentController.BackupEntry(omni, 1));
  }

  @Test
  void candidatePutPreservesOrderedBackupsInResponse() {
    var assignments = mock(ModelAssignmentService.class);
    UUID principal = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    when(assignments.replaceCandidates(org.mockito.ArgumentMatchers.eq(ModelFunction.TUTOR),
        org.mockito.ArgumentMatchers.eq(principal), org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.any(CallerIdentity.class))).thenReturn(
            new ModelAssignmentService.CandidateConfiguration(ModelFunction.TUTOR, false, principal,
                List.of(new ModelAssignmentService.Backup(backup, 1))));
    authenticate();

    var response = controller(assignments).putCandidates("tutor",
        new ModelAssignmentController.CandidatePutRequest(principal,
            List.of(new ModelAssignmentController.BackupEntry(backup, 1))), UUID.randomUUID());

    assertThat(response.enabled()).isFalse();
    assertThat(response.backups()).containsExactly(new ModelAssignmentController.BackupEntry(backup, 1));
    verify(assignments).replaceCandidates(org.mockito.ArgumentMatchers.eq(ModelFunction.TUTOR),
        org.mockito.ArgumentMatchers.eq(principal), org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.any(CallerIdentity.class));
  }

  @Test
  void legacyOperationsRejectAnAdminWithoutTheRequiredScope() {
    authenticate(Set.of(), Set.of("ADMIN"));

    CodedException exception = catchThrowableOfType(
        () -> controller(mock(ModelAssignmentService.class)).get("TUTOR"),
        CodedException.class);

    assertThat(LlmErrorCode.statusOf(exception).value()).isEqualTo(403);
  }

  @Test
  void candidateOperationsRejectAServiceWithoutTheAdminRole() {
    authenticate(Set.of("llm.model-assignment.manage"), Set.of("TEACHER"));

    CodedException exception = catchThrowableOfType(
        () -> controller(mock(ModelAssignmentService.class)).candidates("TUTOR"),
        CodedException.class);

    assertThat(LlmErrorCode.statusOf(exception).value()).isEqualTo(403);
  }

  @Test
  void anUnassignedFunctionAnswers200WithANullDeploymentOnTheWire() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    when(assignments.load(ModelFunction.AUTHORING)).thenReturn(java.util.Optional.empty());
    authenticate();
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(assignments))
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.get("/api/llm/model-assignments/authoring")
            .header("X-Request-Id", "request-43"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.model_deployment_id").hasJsonPath())
        .andExpect(jsonPath("$.model_deployment_id").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void anUnassignedCandidateChainIs404WithModelNotAssigned() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(java.util.Optional.empty());
    authenticate();
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(assignments))
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.get("/api/llm/model-assignments/tutor/candidates")
            .header("X-Request-Id", "request-44"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("model_not_assigned"))
        .andExpect(jsonPath("$.code").value("LLM_MODEL_NOT_ASSIGNED"));
  }

  @Test
  void anUnassignedFunctionMapsToItsOwnServiceUnavailableNotToStorage() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    when(assignments.load(ModelFunction.AUTHORING)).thenThrow(
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException(
            ModelFunction.AUTHORING));
    authenticate();
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(assignments))
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.get("/api/llm/model-assignments/authoring")
            .header("X-Request-Id", "request-45"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("model_not_assigned"))
        .andExpect(jsonPath("$.code").value("LLM_MODEL_NOT_ASSIGNED"))
        .andExpect(jsonPath("$.params.dependency").doesNotExist())
        .andExpect(jsonPath("$.detail").value("La función no tiene modelo asignado"));
  }

  @Test
  void assignmentStorageFailureMapsToASafeServiceUnavailableProblem() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    when(assignments.load(ModelFunction.TUTOR)).thenThrow(
        new ModelAssignmentPersistenceException(new CannotGetJdbcConnectionException("jdbc password")));
    authenticate();
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(assignments))
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.get("/api/llm/model-assignments/tutor")
            .header("X-Request-Id", "request-42"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.detail").value("No se pudo administrar la configuración de modelos"))
        .andExpect(jsonPath("$.request_id").value("request-42"))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("password"))));
  }

  @Test
  void aDelegatingServiceWithoutAdminRoleCanReadAndAssign() {
    var assignments = mock(ModelAssignmentService.class);
    UUID deploymentId = UUID.randomUUID();
    when(assignments.load(ModelFunction.EVALUATOR)).thenReturn(java.util.Optional.of(chain(deploymentId)));
    authenticateService("backoffice-service", Set.of("llm.model-assignment.manage"),
        UUID.randomUUID().toString());
    var controller = delegatingController(assignments);

    assertThat(controller.get("EVALUATOR").modelDeploymentId()).isEqualTo(deploymentId);
    controller.put("EVALUATOR", new ModelAssignmentController.Assignment(deploymentId), UUID.randomUUID());
    verify(assignments).replaceSingle(org.mockito.ArgumentMatchers.eq(ModelFunction.EVALUATOR),
        org.mockito.ArgumentMatchers.eq(deploymentId), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void aServiceOutsideTheDelegatingListIsForbiddenWithoutAdminRole() {
    authenticateService("courses-service", Set.of("llm.model-assignment.manage"),
        UUID.randomUUID().toString());
    var controller = delegatingController(mock(ModelAssignmentService.class));

    assertThatThrownBy(() -> controller.get("EVALUATOR"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403));
  }

  @Test
  void aDelegatingServiceNeedsAValidDelegatedUserAndTheScope() {
    var controller = delegatingController(mock(ModelAssignmentService.class));

    authenticateService("backoffice-service", Set.of("llm.model-assignment.manage"), null);
    assertThatThrownBy(() -> controller.get("EVALUATOR"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403));

    authenticateService("backoffice-service", Set.of("llm.model-assignment.manage"), "no-es-uuid");
    assertThatThrownBy(() -> controller.get("EVALUATOR"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403));

    authenticateService("backoffice-service", Set.of("otro.scope"), UUID.randomUUID().toString());
    assertThatThrownBy(() -> controller.get("EVALUATOR"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403));
  }

  private static ModelAssignmentController delegatingController(ModelAssignmentService assignments) {
    return new ModelAssignmentController(assignments, "backoffice-service",
        "llm.model-assignment.manage", "backoffice-service");
  }

  @Test
  void anAdminUserFromTheGatewayAssignsWithoutBackoffice() {
    var assignments = mock(ModelAssignmentService.class);
    UUID deploymentId = UUID.randomUUID();
    UUID admin = authenticateUser(Set.of("ADMIN"));

    controller(assignments).put("moderator", new ModelAssignmentController.Assignment(deploymentId),
        UUID.randomUUID());

    verify(assignments).replaceSingle(org.mockito.ArgumentMatchers.eq(ModelFunction.MODERATOR),
        org.mockito.ArgumentMatchers.eq(deploymentId),
        org.mockito.ArgumentMatchers.argThat(actor -> actor.user() && admin.equals(actor.delegatedUserId())));
  }

  @Test
  void theAgentWithoutAModelAnswersNullsInsteadOfTheTutorModelOrAnError() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    when(assignments.load(ModelFunction.AGENT)).thenReturn(java.util.Optional.empty());
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(java.util.Optional.of(chain(UUID.randomUUID())));
    authenticateUser(Set.of("ADMIN"));

    var answer = controller(assignments).get("agent");

    assertThat(answer.modelDeploymentId()).as("200 con el agente apagado, no un 404 ni un 409").isNull();
    assertThat(answer.inheritedFrom()).isNull();
    verify(assignments, org.mockito.Mockito.never()).load(ModelFunction.TUTOR);
    assertThat(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(answer))
        .as("los dos campos viajan, en null")
        .isEqualTo("{\"model_deployment_id\":null,\"inherited_from\":null}");
  }

  @Test
  void resettingTheAgentLeavesItWithoutAModelAndNeverAnswersTheTutorOne() {
    var assignments = mock(ModelAssignmentService.class);
    UUID tutor = UUID.randomUUID();
    when(assignments.load(ModelFunction.AGENT)).thenReturn(java.util.Optional.empty());
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(java.util.Optional.of(chain(tutor)));
    authenticateUser(Set.of("ADMIN"));

    var answer = controller(assignments).deleteAgent();

    verify(assignments).resetGlobal(ModelFunction.AGENT);
    assertThat(answer.modelDeploymentId()).as("sin modelo: el agente queda apagado").isNull();
    assertThat(answer.inheritedFrom()).isNull();
    verify(assignments, org.mockito.Mockito.never()).load(ModelFunction.TUTOR);
  }

  @Test
  void onlyTheAgentCanBeResetOtherFunctionsHaveNoDeleteRoute() throws Exception {
    var assignments = mock(ModelAssignmentService.class);
    authenticateUser(Set.of("ADMIN"));
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(assignments))
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(new ApiExceptionHandler()).build();

    mvc.perform(MockMvcRequestBuilders.delete("/api/llm/model-assignments/tutor")
            .header("X-Request-Id", "request-45"))
        .andExpect(status().isMethodNotAllowed());
    org.mockito.Mockito.verifyNoInteractions(assignments);
  }

  @Test
  void putAnswersWithoutTheInheritedFromTheClientSent() {
    var assignments = mock(ModelAssignmentService.class);
    UUID deploymentId = UUID.randomUUID();
    authenticateUser(Set.of("ADMIN"));

    var answer = controller(assignments).put("agent",
        new ModelAssignmentController.Assignment(deploymentId, "TUTOR"), UUID.randomUUID());

    assertThat(answer.modelDeploymentId()).isEqualTo(deploymentId);
    assertThat(answer.inheritedFrom()).isNull();
  }

  private static void assertUnknownFunction(Throwable error, String field) {
    var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(coded.errors()).hasSize(1);
    assertThat(coded.errors().getFirst()).containsEntry("field", field)
        .containsEntry("code", "VALIDATION_INVALID_VALUE");
    assertThat(coded.errors().getFirst().get("params")).isEqualTo(Map.of("allowed",
        List.of("TUTOR", "EVALUATOR", "MODERATOR", "GENERATOR", "AUTHORING", "EMBEDDING", "SOCIAL_MODERATION",
            "OPEN_ANSWER_GRADER", "PRACTICAL_GRADER", "AGENT", "CODE_AGENT", "CALIBRATION_COPILOT", "EVALUATOR_B", "EVALUATOR_ARBITER")));
  }

  private static UUID authenticateUser(Set<String> roles) {
    UUID userId = UUID.randomUUID();
    var auth = new UsernamePasswordAuthenticationToken(userId.toString(), "n/a",
        roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
    auth.setDetails(new GatewayCallerDetails(userId.toString(), "request", "trace", Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(auth);
    return userId;
  }

  private static void authenticateService(String service, Set<String> scopes, String delegated) {
    var auth = new UsernamePasswordAuthenticationToken(service, "n/a",
        scopes.stream().map(SimpleGrantedAuthority::new).toList());
    auth.setDetails(new GatewayCallerDetails(delegated, "request", "trace", Set.of(), Set.of()));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private static ModelAssignmentController controller(ModelAssignmentService assignments) {
    return new ModelAssignmentController(assignments, "admin-service", "llm.model-assignment.manage", "");
  }

  private static ModelCandidateChainPort.RuntimeChain chain(UUID deploymentId) {
    return new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true,
        List.of(new ModelCandidateChainPort.ModelCandidate(0,
            new ModelDeploymentSummary(deploymentId, "fake", "model", "1", "ENABLED"), UUID.randomUUID())));
  }

  private static void authenticate() {
    authenticate(Set.of("llm.model-assignment.manage"), Set.of("ADMIN"));
  }

  private static void authenticate(Set<String> scopes, Set<String> roles) {
    UUID actor = UUID.randomUUID();
    var auth = new UsernamePasswordAuthenticationToken("admin-service", "n/a",
        scopes.stream().map(SimpleGrantedAuthority::new).toList());
    auth.setDetails(new GatewayCallerDetails(actor.toString(), "request", "trace", Set.of(), roles));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }
}
