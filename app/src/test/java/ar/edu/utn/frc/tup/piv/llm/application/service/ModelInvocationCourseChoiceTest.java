package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** HU 10113 (ADR-027): lo que eligió el curso se usa tal cual; si falla, no cae a los respaldos
 * globales sin que nadie lo decida. Sin elección del curso, la función sigue con lo global. */
class ModelInvocationCourseChoiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final ModelDeploymentSummary GLOBAL =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "global-moderator", "1", "ENABLED");
  private static final ModelDeploymentSummary OWN =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "course-moderator", "1", "ENABLED");
  private static final ModelDeploymentSummary BACKUP =
      new ModelDeploymentSummary(UUID.randomUUID(), "fake", "global-backup", "1", "ENABLED");

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final FunctionFallbackPort fallbacks = mock(FunctionFallbackPort.class);

  private ModelInvocationService service(ModelInvocationPort adapter) {
    when(configs.findConfiguration(ModelFunction.MODERATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(GLOBAL.id(), true)));
    when(configs.findConfiguration(ModelFunction.MODERATOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(OWN.id(), true)));
    when(configs.courseOverrides(ModelFunction.MODERATOR, COURSE)).thenReturn(true);
    for (var deployment : List.of(GLOBAL, OWN, BACKUP)) {
      when(deployments.byId(deployment.id())).thenReturn(Optional.of(deployment));
    }
    when(fallbacks.findFallbackDeployments(ModelFunction.MODERATOR)).thenReturn(List.of(BACKUP.id()));
    return new ModelInvocationService(configs, deployments, List.of(adapter), GatewayExecutor.disabled(),
        Optional.empty(), Optional.of(fallbacks));
  }

  private static ModelInvocationPort failingExceptBackup() {
    return new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        if (invocation.deployment().id().equals(BACKUP.id())) {
          return new ModelInvocationResult("respaldo global", "fake", BACKUP.modelId());
        }
        throw new IllegalStateException("el proveedor no responde");
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "fake";
      }
    };
  }

  private static ModelInvocationResult moderate(ModelInvocationService service, UUID course) {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, null),
        () -> service.invoke(ModelFunction.MODERATOR, "system", "mensaje", Duration.ofSeconds(1)));
  }

  @Test
  void theCourseModeratorDoesNotFallBackToTheGlobalBackups() {
    var service = service(failingExceptBackup());

    assertThatThrownBy(() -> moderate(service, COURSE)).hasMessageContaining("Fallo al invocar el modelo de moderator");

    verify(fallbacks, never()).findFallbackDeployments(any());
    verify(fallbacks, never()).recordSwitch(any(), any(), any(), any(), any());
  }

  @Test
  void withoutACourseChoiceTheGlobalBackupsStillApply() {
    var service = service(failingExceptBackup());

    var result = moderate(service, null);

    assertThat(result.text()).isEqualTo("respaldo global");
    verify(fallbacks).findFallbackDeployments(ModelFunction.MODERATOR);
  }

  @Test
  void aCourseThatDidNotChooseKeepsTheGlobalBackups() {
    var service = service(failingExceptBackup());
    UUID other = UUID.randomUUID();
    when(configs.findConfiguration(ModelFunction.MODERATOR, other))
        .thenReturn(Optional.of(new FunctionModelConfiguration(GLOBAL.id(), true)));

    var result = moderate(service, other);

    assertThat(result.text()).isEqualTo("respaldo global");
  }
}
