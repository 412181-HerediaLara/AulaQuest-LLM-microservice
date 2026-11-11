package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseKeyRoutingTest {
  @Test
  void aTutorChainWhoseModelCannotAnswerSkipsThePrefetchInsteadOfFailing() {
    var chains = mock(ModelCandidateChainPort.class);
    var prefetch = mock(CredentialPrefetchPort.class);
    when(chains.loadRuntime(ModelFunction.TUTOR))
        .thenThrow(new ModelUnavailableException("El deployment resuelto no está disponible"));
    var routing =
        new CourseKeyRouting(
            mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentPort.class),
            Optional.of(chains), Optional.of(prefetch));

    routing.prefetchTutorKey(ModelFunction.TUTOR);

    verifyNoInteractions(prefetch);
  }

  @Test
  void aFunctionWithoutAnAssignedTutorSkipsThePrefetchInsteadOfFailing() {
    var chains = mock(ModelCandidateChainPort.class);
    var prefetch = mock(CredentialPrefetchPort.class);
    when(chains.loadRuntime(ModelFunction.TUTOR))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.TUTOR));
    var routing =
        new CourseKeyRouting(
            mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentPort.class),
            Optional.of(chains), Optional.of(prefetch));

    routing.prefetchTutorKey(ModelFunction.TUTOR);

    verifyNoInteractions(prefetch);
  }

  @Test
  void theCodeAgentPrefetchesTheKeyOfItsOwnPrincipal() {
    var chains = mock(ModelCandidateChainPort.class);
    var prefetch = mock(CredentialPrefetchPort.class);
    UUID credential = UUID.randomUUID();
    var candidate = new ModelCandidateChainPort.ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "fake", "model-a", "1", "ENABLED"), credential);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT))
        .thenReturn(new ModelCandidateChainPort.RuntimeChain(ModelFunction.CODE_AGENT, true, List.of(candidate)));
    var routing = new CourseKeyRouting(mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentPort.class),
        Optional.of(chains), Optional.of(prefetch));

    routing.prefetchTutorKey(ModelFunction.CODE_AGENT);

    verify(prefetch).prefetch(credential);
    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
  }

  @Test
  void aCodeAgentWithoutAChainSkipsThePrefetchAndNeverTriesTheTutorChain() {
    var chains = mock(ModelCandidateChainPort.class);
    var prefetch = mock(CredentialPrefetchPort.class);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.CODE_AGENT));
    var routing = new CourseKeyRouting(mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentPort.class),
        Optional.of(chains), Optional.of(prefetch));

    routing.prefetchTutorKey(ModelFunction.CODE_AGENT);

    verifyNoInteractions(prefetch);
    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
  }
}
