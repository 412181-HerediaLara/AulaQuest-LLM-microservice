package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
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
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(chain(deploymentId));
    authenticate();

    assertThat(controller(assignments).get("TUTOR").modelDeploymentId()).isEqualTo(deploymentId);
  }

  @Test
  void candidatesRejectsKnownNonTutorBeforeReadingDatabase() {
    authenticate();
    assertThatThrownBy(() -> controller(mock(ModelAssignmentService.class)).candidates("evaluator"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("solo está disponible para TUTOR");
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

    ResponseStatusException exception = catchThrowableOfType(
        () -> controller(mock(ModelAssignmentService.class)).get("TUTOR"),
        ResponseStatusException.class);

    assertThat(exception.getStatusCode().value()).isEqualTo(401);
  }

  @Test
  void candidateOperationsRejectAServiceWithoutTheAdminRole() {
    authenticate(Set.of("llm.model-assignment.manage"), Set.of("TEACHER"));

    ResponseStatusException exception = catchThrowableOfType(
        () -> controller(mock(ModelAssignmentService.class)).candidates("TUTOR"),
        ResponseStatusException.class);

    assertThat(exception.getStatusCode().value()).isEqualTo(403);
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

  private static ModelAssignmentController controller(ModelAssignmentService assignments) {
    return new ModelAssignmentController(assignments, "admin-service", "llm.model-assignment.manage");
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
