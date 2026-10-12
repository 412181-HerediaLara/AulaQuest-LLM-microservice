package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationSeverityCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyCalibration;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** MOD-H10b (H10b-T03) contra la base real: calibrar con las respuestas guardadas, sin llamar a nadie. El
 * proveedor es un falso con su propio modelo y responde según la etiqueta del corpus. */
class ModerationPolicyCalibrationIT extends AbstractIntegrationIT {

  @Autowired private ModerationCorpusPort corpus;
  @Autowired private ModerationProviderResponsePort responses;
  @Autowired private ReloadableSeverityClassifier active;

  private ModerationCorpusPort watched;

  private ModerationPolicyCalibrationService service(ModerationClassifierPort... providers) {
    watched = mock(ModerationCorpusPort.class, delegatesTo(corpus));
    return new ModerationPolicyCalibrationService(watched, responses,
        FakeProviders.port(List.of(providers), List.of()),
        new ModerationSeverityCalibrationService(active));
  }

  private List<CorpusCase> calibrationSet() {
    return corpus.all(CorpusDataset.CALIBRATION);
  }

  @Test
  void withEveryAnswerStoredItRecommendsAPolicyThatBlocksWhatMustBlockWithoutFalsePositives() {
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    FakeProviders.store(responses, omni, calibrationSet(), c -> false);

    PolicyCalibration result = service(omni).calibrate();

    assertThat(result.providers()).hasSize(1);
    PolicyCalibration.Provider one = result.providers().get(0);
    assertThat(one.provider()).isEqualTo("omni-moderation");
    assertThat(one.tally().blocking()).isPositive();
    assertThat(one.tally().blocked()).isEqualTo(one.tally().blocking());
    assertThat(one.tally().falsePositives()).isZero();
    assertThat(one.recommended().byCategory()).isFalse();
    assertThat(one.recommended().thresholds().media()).isLessThanOrEqualTo(0.95);
    assertThat(one.matchesActive()).isFalse();
  }

  @Test
  void aMissingAnswerIsAConflictThatSaysHowManyAndNothingIsCalibrated() {
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    List<CorpusCase> all = calibrationSet();
    FakeProviders.store(responses, omni, all.subList(3, all.size()), c -> false);

    PolicyRuleViolation conflict =
        catchThrowableOfType(PolicyRuleViolation.class, () -> service(omni).calibrate());

    assertThat(conflict.kind()).isEqualTo(PolicyRuleViolation.Kind.CONFLICT);
    assertThat(conflict.code()).isEqualTo("responses_missing");
    assertThat(conflict.extras().get("missing").toString()).contains("omni-moderation=");
  }

  @Test
  void calibratingNeverAsksForTheGoldenSet() {
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    FakeProviders.store(responses, omni, calibrationSet(), c -> false);

    service(omni).calibrate();

    verify(watched, never()).all(CorpusDataset.GOLDEN);
    verify(watched).all(CorpusDataset.CALIBRATION);
  }

  @Test
  void withoutProvidersThereIsNothingToCalibrate() {
    PolicyRuleViolation violation =
        catchThrowableOfType(PolicyRuleViolation.class, () -> service().calibrate());

    assertThat(violation.kind()).isEqualTo(PolicyRuleViolation.Kind.INVALID);
    assertThat(violation.code()).isEqualTo("provider_not_enabled");
  }

}
