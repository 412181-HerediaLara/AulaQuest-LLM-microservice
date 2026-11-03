package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La atribucion abierta por quien invoca llega hasta la fila que guarda el Gateway. */
class AiCallAttributionPropagationTest {

  private static final String SCORES =
      "{\"autonomy\":70,\"clarity\":65,\"progression\":80,\"compliance\":90,\"efficiency\":60}";
  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "fake", "m", "1", "enabled");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");

  private final List<AiCallEntry> saved = new ArrayList<>();

  private final AiCallLogPort port =
      new AiCallLogPort() {
        @Override
        public void save(AiCallEntry entry) {
          saved.add(entry);
        }

        @Override
        public List<AiDailyUsage> successfulUsageSince(Instant since) {
          return List.of();
        }
      };

  private final GatewayUsageLog usage =
      new GatewayUsageLog(
          null,
          new AiCallCostCalculator(new GatewayProperties(), null, null),
          AiCallLogWriter.synchronous(port),
          null);

  private static ModelInvocationPort provider() {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        return new ModelInvocationResult(SCORES, "fake", "m", 10, 5);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "m";
      }
    };
  }

  private static FunctionModelConfigRepository configsFor(ModelFunction function) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.findConfiguration(function))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT_ID, true)));
    when(configs.find(function))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    // Con curso en el scope se consulta la del curso, que cae a la global.
    when(configs.find(org.mockito.ArgumentMatchers.eq(function), org.mockito.ArgumentMatchers.any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    return configs;
  }

  private static ModelDeploymentRepository deployments() {
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(Optional.of(DEPLOYMENT));
    return deployments;
  }

  private ModelInvocationService service(ModelFunction function) {
    return ModelInvocationServiceTestFactory.create(
        configsFor(function),
        deployments(),
        List.of(provider()),
        GatewayPolicy.disabled(),
        new GatewayBudget(),
        usage);
  }

  @Test
  void modelInvocationInsideAScopeStoresTheAttributionOfTheCaller() {
    var attribution = new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, USER);

    AiCallScope.with(
        attribution,
        () -> service(ModelFunction.EVALUATOR).invoke(ModelFunction.EVALUATOR, "sys", "intento", Duration.ofSeconds(1)));

    assertThat(saved).hasSize(1);
    assertThat(saved.getFirst().attribution()).isEqualTo(attribution);
    assertThat(saved.getFirst().call().function()).isEqualTo(ModelFunction.EVALUATOR);
  }

  @Test
  void aTutorFunctionCallKeepsTheDomainTheCallerChose() {
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, null);

    AiCallScope.with(
        attribution,
        () -> service(ModelFunction.TUTOR).invoke(ModelFunction.TUTOR, "sys", "mencion", Duration.ofSeconds(1)));

    assertThat(saved.getFirst().call().function()).isEqualTo(ModelFunction.TUTOR);
    assertThat(saved.getFirst().attribution().domain()).isEqualTo(AiCallDomain.AGENT);
    assertThat(saved.getFirst().attribution().userId()).isNull();
  }

  @Test
  void modelInvocationOutsideAnyScopeIsUnattributed() {
    service(ModelFunction.EVALUATOR)
        .invoke(ModelFunction.EVALUATOR, "sys", "intento", Duration.ofSeconds(1));

    assertThat(saved.getFirst().attribution()).isEqualTo(AiCallAttribution.NONE);
    assertThat(saved.getFirst().attribution().domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
  }

  @Test
  void theGeneratorGatewayPathStoresTheAttributionOfTheCaller() {
    var attribution = new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, USER);
    var model =
        new GatewayQuestionModel(
            configsFor(ModelFunction.GENERATOR),
            deployments(),
            provider(),
            new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usage),
            Duration.ofSeconds(2));

    AiCallScope.with(attribution, () -> model.ask("sistema", "usuario"));

    assertThat(saved).hasSize(1);
    assertThat(saved.getFirst().attribution()).isEqualTo(attribution);
    assertThat(saved.getFirst().call().function()).isEqualTo(ModelFunction.GENERATOR);
  }

  @Test
  void theScopeDoesNotLeakIntoTheNextCall() {
    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER),
        () -> service(ModelFunction.EVALUATOR).invoke(ModelFunction.EVALUATOR, "sys", "a", Duration.ofSeconds(1)));

    service(ModelFunction.EVALUATOR).invoke(ModelFunction.EVALUATOR, "sys", "b", Duration.ofSeconds(1));

    assertThat(saved).hasSize(2);
    assertThat(saved.get(0).attribution().domain()).isEqualTo(AiCallDomain.TUTOR);
    assertThat(saved.get(1).attribution()).isEqualTo(AiCallAttribution.NONE);
  }
}
