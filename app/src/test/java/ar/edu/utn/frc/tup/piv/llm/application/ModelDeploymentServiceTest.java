package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelDeploymentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelDeploymentServiceTest {
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ModelDeploymentService service = new ModelDeploymentService(deployments);

  @Test
  void returnsEnabledDeploymentsFromPort() {
    List<ModelDeploymentSummary> enabled = List.of();
    when(deployments.listEnabledDeployments()).thenReturn(enabled);

    assertThat(service.listEnabledDeployments()).isSameAs(enabled);
  }
}
