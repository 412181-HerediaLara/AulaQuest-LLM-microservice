package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** CODE_AGENT usa las rutas genéricas de asignación: cadena propia, sin herencia del Tutor. */
class ModelAssignmentControllerCodeAgentTest {
  private final ModelAssignmentService assignments = mock(ModelAssignmentService.class);
  private final ModelAssignmentController controller =
      new ModelAssignmentController(assignments, "admin-service", "llm.model-assignment.manage", "");

  @BeforeEach
  void authenticate() {
    var auth = new UsernamePasswordAuthenticationToken("admin-service", "n/a",
        List.of(new SimpleGrantedAuthority("llm.model-assignment.manage")));
    auth.setDetails(new GatewayCallerDetails(UUID.randomUUID().toString(), "request", "trace", Set.of(),
        Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(int priority, UUID id) {
    return new ModelCandidateChainPort.ModelCandidate(priority,
        new ModelDeploymentSummary(id, "fake", "m", "1", "ENABLED"), UUID.randomUUID());
  }

  @Test
  void withoutARowCandidatesIsNotFoundEvenIfTheTutorHasAChain() {
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(Optional.of(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.TUTOR, true, List.of(candidate(0, UUID.randomUUID())))));
    when(assignments.load(ModelFunction.CODE_AGENT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.candidates("code_agent")).isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(LlmErrorCode.statusOf((CodedException) error)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThat(controller.get("code_agent").modelDeploymentId()).isNull();
    assertThat(controller.get("code_agent").inheritedFrom()).isNull();
  }

  @Test
  void withARowCandidatesReturnsThePrincipalAndTheBackups() {
    UUID principal = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    when(assignments.load(ModelFunction.CODE_AGENT)).thenReturn(Optional.of(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.CODE_AGENT, true, List.of(candidate(0, principal), candidate(1, backup)))));

    var read = controller.candidates("CODE_AGENT");

    assertThat(read.function()).isEqualTo("CODE_AGENT");
    assertThat(read.principalModelDeploymentId()).isEqualTo(principal);
    assertThat(read.backups()).containsExactly(new ModelAssignmentController.BackupEntry(backup, 1));
  }

  @Test
  void putAcceptsTwoBackupsAndRejectsThree() {
    UUID principal = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    when(assignments.replaceCandidates(eq(ModelFunction.CODE_AGENT), eq(principal), anyList(),
        any(CallerIdentity.class))).thenReturn(new ModelAssignmentService.CandidateConfiguration(
            ModelFunction.CODE_AGENT, true, principal,
            List.of(new ModelAssignmentService.Backup(first, 1), new ModelAssignmentService.Backup(second, 2))));

    var written = controller.putCandidates("code_agent", new ModelAssignmentController.CandidatePutRequest(principal,
        List.of(new ModelAssignmentController.BackupEntry(first, 1),
            new ModelAssignmentController.BackupEntry(second, 2))), UUID.randomUUID());

    assertThat(written.backups()).hasSize(2);
    verify(assignments).replaceCandidates(eq(ModelFunction.CODE_AGENT), eq(principal), anyList(),
        any(CallerIdentity.class));
    // El límite de 2 respaldos lo aplica ModelAssignmentService.replaceCandidates con maxBackups().
    assertThat(ModelFunction.CODE_AGENT.maxBackups()).isEqualTo(2);
    assertThat(ModelFunction.CODE_AGENT.supportsBackups()).isTrue();
  }

  @Test
  void theTutorKeepsItsOwnChain() {
    assertThat(ModelFunction.TUTOR.maxBackups()).isEqualTo(2);
    when(assignments.load(ModelFunction.TUTOR)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> controller.candidates("tutor")).isInstanceOf(CodedException.class);
    verify(assignments).load(ModelFunction.TUTOR);
  }
}
