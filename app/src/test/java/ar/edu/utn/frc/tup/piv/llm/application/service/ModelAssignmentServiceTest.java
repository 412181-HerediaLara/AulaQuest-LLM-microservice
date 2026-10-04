package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ModelAssignmentServiceTest {
  @Test
  void legacyReplacementKeepsNonTutorAssignmentsOutsideCandidateEligibility() {
    var configs = mock(FunctionModelConfigRepository.class);
    var candidates = mock(FunctionModelCandidateRepository.class);
    var providers = mock(ProviderRegistry.class);
    var service = new ModelAssignmentService(configs, candidates, providers);
    var deploymentId = UUID.randomUUID();
    var actor = new CallerIdentity("admin-service", null, "request-1", null);

    service.replaceSingle(ModelFunction.EVALUATOR, deploymentId, actor);

    var ordered = inOrder(candidates, configs);
    ordered.verify(candidates).lock(ModelFunction.EVALUATOR);
    ordered.verify(configs).upsert(ModelFunction.EVALUATOR, deploymentId, actor);
    ordered.verify(candidates).deleteBackups(ModelFunction.EVALUATOR);
    verifyNoInteractions(providers);
  }
}
