package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Un curso con equipo certificado sigue corrigiendo con A, B y árbitro aunque el
 * candidato A esté archivado. Archivar no lo apaga (ver 40b97faee): el adaptador
 * lo busca con el lookup de runtime, que lo encuentra. El test simula el archivado
 * con {@code forId} sin stub (devuelve vacío, como si excluyera los archivados):
 * si el adaptador vuelve a depender de {@code forId} para el evaluador, falla.
 */
class ArchivedCertifiedTeamKeepsCorrectingTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String MODEL = "gpt-6-luna";

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID credentialId = UUID.randomUUID();
  /** Candidato A del equipo certificado: archivado. */
  private final UUID evaluatorA = UUID.randomUUID();
  private final UUID evaluatorB = UUID.randomUUID();
  private final UUID arbiter = UUID.randomUUID();

  private LangChain4jModelAdapter adapter() {
    for (UUID id : List.of(evaluatorA, evaluatorB, arbiter)) {
      var deployment = new Deployment(
          new DeploymentIdentity(id, credentialId, "opencode-go", "API", MODEL),
          new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
      when(deployments.runtimeDeployment(id)).thenReturn(Optional.of(deployment));
      when(gateway.invoke(eq(id), any(Credential.class), any(ProviderInvocation.class)))
          .thenReturn(new ProviderReply("{}", 1, 1, "fp"));
    }
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "opencode-go", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    var team = new EvaluationTeamSettings(MODEL, "medium", 6000, "qwen3.8-flash", "none", 1500);
    return new LangChain4jModelAdapter(deployments, gateway,
        new OutputTokenCaps(2048, 2048, 8192, 1024, 2048, 2000),
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS),
        PracticalGraderSampling.NONE, CopilotReasoningEffort.unset(), team);
  }

  private void invokeAndExpectReachedDeployment(ModelFunction function, UUID deploymentId) {
    var request = new ModelInvocationRequest(function, "system", "user", TIMEOUT, MODEL, false);
    assertThatCode(() -> adapter().invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "opencode-go", MODEL, "1", "ENABLED"), null, null, null, null)))
        .doesNotThrowAnyException();
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class));
  }

  @Test
  void evaluatorAArchivedStillCorrectsWithItsCertifiedDeployment() {
    invokeAndExpectReachedDeployment(ModelFunction.EVALUATOR, evaluatorA);
  }

  @Test
  void evaluatorBOfTheCertifiedTeamStillCorrects() {
    invokeAndExpectReachedDeployment(ModelFunction.EVALUATOR_B, evaluatorB);
  }

  @Test
  void arbiterOfTheCertifiedTeamStillCorrects() {
    invokeAndExpectReachedDeployment(ModelFunction.EVALUATOR_ARBITER, arbiter);
  }
}
