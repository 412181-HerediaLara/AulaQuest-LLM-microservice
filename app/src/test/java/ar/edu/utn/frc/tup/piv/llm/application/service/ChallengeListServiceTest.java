package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort.ChallengeSummary;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChallengeListServiceTest {
  @Test
  void returnsWhatChallengesReportsWithoutFilteringByStatus() {
    var port = mock(ChallengeListPort.class);
    var caller = new CallerIdentity("gateway", UUID.randomUUID(), "req", "tp");
    UUID cohort = UUID.randomUUID();
    var all = List.of(
        new ChallengeSummary(UUID.randomUUID(), "A", "PUBLISHED"),
        new ChallengeSummary(UUID.randomUUID(), "B", "DRAFT"),
        new ChallengeSummary(UUID.randomUUID(), "C", "ARCHIVED"));
    when(port.challengesOf(cohort, caller)).thenReturn(all);

    assertThat(new ChallengeListService(port).list(cohort, caller)).containsExactlyElementsOf(all);
  }
}
