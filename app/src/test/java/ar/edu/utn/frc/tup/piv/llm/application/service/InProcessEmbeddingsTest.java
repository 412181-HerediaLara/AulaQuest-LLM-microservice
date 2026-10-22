package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Embeddings en proceso: solo ONNX local habilitado, del curso o global. */
class InProcessEmbeddingsTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  private FunctionModelAssignmentPort configs;
  private ModelDeploymentPort deployments;
  private InProcessEmbeddings inProcess;

  @BeforeEach
  void setUp() {
    configs = mock(FunctionModelAssignmentPort.class);
    deployments = mock(ModelDeploymentPort.class);
    inProcess = new InProcessEmbeddings(configs, deployments);
  }

  private void deployment(String provider) {
    when(deployments.byId(DEPLOYMENT))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, provider, "m", "1", "ACTIVE")));
  }

  @Test
  void onnxLocalDelCursoEsEnProceso() {
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, true)));
    deployment(InProcessEmbeddings.PROVIDER);

    assertThat(inProcess.forCourse(COHORT)).isTrue();
  }

  @Test
  void sinModeloPropioUsaElGlobal() {
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT)).thenReturn(Optional.empty());
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, true)));
    deployment(InProcessEmbeddings.PROVIDER);

    assertThat(inProcess.forCourse(COHORT)).isTrue();
  }

  @Test
  void proveedorExternoNoEsEnProceso() {
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, true)));
    deployment("gemini");

    assertThat(inProcess.forCourse(COHORT)).isFalse();
  }

  @Test
  void funcionDeshabilitadaNoEsEnProceso() {
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT))
        .thenReturn(Optional.of(new FunctionModelConfiguration(DEPLOYMENT, false)));
    deployment(InProcessEmbeddings.PROVIDER);

    assertThat(inProcess.forCourse(COHORT)).isFalse();
  }

  @Test
  void sinCursoOFallaDelPuertoNoEsEnProceso() {
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT))
        .thenThrow(new IllegalStateException("db caída"));

    assertThat(inProcess.forCourse(null)).isFalse();
    assertThat(inProcess.forCourse(COHORT)).isFalse();
  }
}
