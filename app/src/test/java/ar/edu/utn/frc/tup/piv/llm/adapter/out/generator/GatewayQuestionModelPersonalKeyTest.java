package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El generador sale con la key personal del docente que pidió, si la activó;
 * si falla, error explicado y nunca la key del sistema. */
class GatewayQuestionModelPersonalKeyTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final AiCallAttribution ASKED = new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, TEACHER);
  private static final ModelCandidate PERSONAL = new ModelCandidate(0,
      new ModelDeploymentSummary(UUID.randomUUID(), "Fake", "teacher-gen", "1", "ENABLED"), UUID.randomUUID());

  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final PersonalKeyRouting personalKeys = mock(PersonalKeyRouting.class);
  private final GatewayQuestionModel model = new GatewayQuestionModel(configs, deployments, adapter,
      GatewayExecutor.disabled(), Duration.ofSeconds(2)).withPersonalKeys(personalKeys);

  @Test
  void theTeachersActivatedKeyAnswersInsteadOfTheGlobalGenerator() {
    when(personalKeys.generator(ASKED)).thenReturn(Optional.of(PERSONAL));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("{}", "fake", "teacher-gen", 3, 2));

    var reply = AiCallScope.with(ASKED, () -> model.ask("system", "user"));

    assertThat(reply.model()).isEqualTo("teacher-gen");
    verify(configs, never()).find(ModelFunction.GENERATOR);
    verify(configs, never()).find(ModelFunction.GENERATOR, COURSE);
  }

  @Test
  void aFailingTeacherKeyIsAnExplainedErrorWithoutFallingBackToTheSystem() {
    when(personalKeys.generator(ASKED)).thenReturn(Optional.of(PERSONAL));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(new IllegalStateException("401 del proveedor"));

    assertThatThrownBy(() -> AiCallScope.with(ASKED, () -> model.ask("system", "user")))
        .isInstanceOf(PersonalKeyFailureException.class)
        .hasMessage(PersonalKeyFailureException.DETAIL);
    verify(configs, never()).find(ModelFunction.GENERATOR);
    verify(configs, never()).find(ModelFunction.GENERATOR, COURSE);
  }

  @Test
  void withoutAnActivationTheGlobalGeneratorAnswersAsBefore() {
    when(personalKeys.generator(any())).thenReturn(Optional.empty());
    UUID global = UUID.randomUUID();
    // Sin fila del curso, la consulta por curso devuelve la global.
    when(configs.find(ModelFunction.GENERATOR, COURSE)).thenReturn(Optional.of(
        new FunctionModelConfigRepository.Config(global, true)));
    when(deployments.byId(global)).thenReturn(Optional.of(new ModelDeploymentSummary(global, "Fake", "global-gen", "1",
        "ENABLED")));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("{}", "fake", "global-gen", 3, 2));

    assertThat(AiCallScope.with(ASKED, () -> model.ask("system", "user")).model()).isEqualTo("global-gen");
    verify(configs).find(ModelFunction.GENERATOR, COURSE);
    verify(configs, never()).find(ModelFunction.GENERATOR);
  }

  @Test
  void theGeneratorUsesTheEffectiveCourseAssignmentInsteadOfTheGlobalOne() {
    UUID courseDeployment = UUID.randomUUID();
    when(configs.find(ModelFunction.GENERATOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(courseDeployment, true)));
    when(deployments.byId(courseDeployment))
        .thenReturn(Optional.of(new ModelDeploymentSummary(courseDeployment, "Fake", "course-gen", "1", "ENABLED")));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("{}", "fake", "course-gen", 3, 2));

    assertThat(AiCallScope.with(ASKED, () -> model.ask("system", "user")).model()).isEqualTo("course-gen");
    verify(configs, never()).find(ModelFunction.GENERATOR);
  }
}
