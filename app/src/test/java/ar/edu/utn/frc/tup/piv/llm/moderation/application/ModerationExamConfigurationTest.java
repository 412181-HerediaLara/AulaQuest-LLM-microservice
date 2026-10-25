package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A passing exam cannot certify a different model or prompt configuration. */
class ModerationExamConfigurationTest {
  @Test
  void changingModelRequiresANewExamWhileTheCurrentConfigurationPasses() {
    var golden = mock(ModerationGoldenPort.class);
    var providers = mock(ModerationProvidersPort.class);
    var classifier = mock(ModerationClassifierPort.class);
    var policy = mock(PolicyRecord.class);
    var current = new ProviderConfig("provider", "model", "prompt-v1");
    when(policy.examHash()).thenReturn("hash");
    when(policy.corpus()).thenReturn(new PolicyRecord.Corpus("hash", Map.of(), Map.of(), 1));
    when(providers.deciding()).thenReturn(List.of("provider"));
    when(providers.cacheable()).thenReturn(List.of(classifier));
    when(classifier.providerId()).thenReturn("provider");
    when(classifier.config()).thenReturn(Optional.of(current));
    when(golden.exams("hash", 1)).thenReturn(List.of(new ExamResult(
        new ExamResult.Pairing("hash", 1, current.identityFingerprint()), "provider",
        new ExamResult.Tally(20, 10, 10, 10), new ExamResult.Failures(List.of(), List.of()), null)));
    var rule = new PolicyActivationRule(golden, providers);
    rule.require(policy, null);
    when(classifier.config()).thenReturn(Optional.of(new ProviderConfig("provider", "new-model", "prompt-v1")));
    assertThatThrownBy(() -> rule.require(policy, "exception does not replace an exam"))
        .isInstanceOf(PolicyRuleViolation.class).hasMessageContaining("examen");
  }
}
