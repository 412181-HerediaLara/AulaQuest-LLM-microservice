package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import java.util.Optional;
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

    routing.prefetchTutorKey();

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

    routing.prefetchTutorKey();

    verifyNoInteractions(prefetch);
  }
}
