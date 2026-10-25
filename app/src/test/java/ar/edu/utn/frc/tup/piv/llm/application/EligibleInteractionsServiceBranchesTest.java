package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EligibleInteractionsService;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EligibleInteractionsServiceBranchesTest {
  private final EligibleInteractionsService service = new EligibleInteractionsService(false);
  private static final UUID SAMPLE_ONE = UUID.fromString("e1111111-1111-1111-1111-111111111111");
  private static final UUID SAMPLE_TWO = UUID.fromString("e2222222-2222-2222-2222-222222222222");

  @Test
  void unknownInteractionHasNoPreview() {
    assertThat(service.anonymizePreview(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
  }

  @Test
  void secondSampleIsNeverReturnedAsRealEvidence() {
    assertThat(service.anonymizePreview(UUID.randomUUID(), SAMPLE_TWO)).isEmpty();
  }

  @Test
  void firstSampleIsNeverReturnedAsRealEvidence() {
    assertThat(service.anonymizePreview(UUID.randomUUID(), SAMPLE_ONE)).isEmpty();
  }

  @Test
  void differentCoursesHaveNoInventedCandidates() {
    assertThat(service.listEligible(UUID.randomUUID())).isEmpty();
    assertThat(service.listEligible(UUID.randomUUID())).isEmpty();
  }

  @Test
  void enablingAnUnavailableSourceFailsExplicitlyInsteadOfServingSamples() {
    var enabled = new EligibleInteractionsService(true);
    assertThatThrownBy(() -> enabled.listEligible(UUID.randomUUID()))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> enabled.anonymizePreview(UUID.randomUUID(), SAMPLE_ONE))
        .isInstanceOf(CodedException.class);
  }
}
