package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El modelo con el que arranca una corrida institucional: el elegido en el pedido o el objetivo global. */
class InstitutionalCalibrationAdapterTest {
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final InstitutionalCalibrationAdapter adapter = new InstitutionalCalibrationAdapter(runs, deployments, TestOrganization.scope());

  private static ProviderCredentialRepository.Deployment deployment(UUID id) {
    var deployment = mock(ProviderCredentialRepository.Deployment.class);
    when(deployment.id()).thenReturn(id);
    return deployment;
  }

  private void stubRun() {
    var run = mock(CalibrationRunRepository.Run.class);
    when(run.id()).thenReturn(UUID.randomUUID());
    when(run.rubricVersionId()).thenReturn(RUBRIC);
    when(run.goldenSetVersionId()).thenReturn(GOLDEN);
    when(run.state()).thenReturn("QUEUED");
    when(runs.createPlatform(any(), eq(KEY), eq("hash"), eq(ACTOR))).thenReturn(run);
  }

  @Test
  void withoutAPickedModelTheGlobalTargetIsUsed() {
    UUID target = UUID.randomUUID();
    var global = deployment(target);
    when(deployments.calibrationTarget()).thenReturn(Optional.of(global));
    stubRun();

    adapter.start(GOLDEN, RUBRIC, KEY, "hash", ACTOR, null);

    var sent = ArgumentCaptor.forClass(CalibrationRunRepository.CalibrationTarget.class);
    verify(runs).createPlatform(sent.capture(), eq(KEY), eq("hash"), eq(ACTOR));
    assertThat(sent.getValue().deployment()).isEqualTo(target);
  }

  @Test
  void withoutAPickedModelNorAGlobalTargetItAsksToSelectOne() {
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> adapter.requireCandidate(null)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED));
  }

  @Test
  void aPickedCandidateIsUsedEvenWhenItIsNotTheGlobalTarget() {
    UUID picked = UUID.randomUUID();
    var other = deployment(UUID.randomUUID());
    var chosen = deployment(picked);
    when(deployments.deployments()).thenReturn(List.of(other, chosen));
    stubRun();

    adapter.start(GOLDEN, RUBRIC, KEY, "hash", ACTOR, picked);

    var sent = ArgumentCaptor.forClass(CalibrationRunRepository.CalibrationTarget.class);
    verify(runs).createPlatform(sent.capture(), eq(KEY), eq("hash"), eq(ACTOR));
    assertThat(sent.getValue().deployment()).isEqualTo(picked);
    assertThatCode(() -> adapter.requireCandidate(picked)).doesNotThrowAnyException();
  }

  @Test
  void aPickedModelThatIsNotACandidateIsA422OnDeploymentId() {
    var known = deployment(UUID.randomUUID());
    when(deployments.deployments()).thenReturn(List.of(known));

    assertThatThrownBy(() -> adapter.requireCandidate(UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.getMessage()).contains("candidato"));
  }
}
