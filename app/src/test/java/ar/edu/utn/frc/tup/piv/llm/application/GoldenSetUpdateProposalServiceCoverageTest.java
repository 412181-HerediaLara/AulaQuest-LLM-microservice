package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetUpdateProposalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GoldenSetUpdateProposalServiceCoverageTest {
  @Test
  void proposesForPublishedBaseAndExpiresThatFamilyRuns() {
    var proposals = mock(GoldenSetUpdateProposalPort.class);
    var expirations = mock(CalibrationExpirationService.class);
    var service = new GoldenSetUpdateProposalService(proposals, expirations);
    UUID base = UUID.randomUUID(), family = UUID.randomUUID();
    when(proposals.familyOfBaseVersion(base)).thenReturn(family);
    when(proposals.createForPublishedBase(base)).thenReturn(2);
    assertThat(service.proposeForPublishedBase(base)).isEqualTo(2);
    verify(expirations).expireByGoldenSet(family);
  }

  @Test
  void listsPendingProposalsForACourse() {
    var proposals = mock(GoldenSetUpdateProposalPort.class);
    var service =
        new GoldenSetUpdateProposalService(
            proposals, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID();
    var proposal =
        new GoldenSetUpdateProposal(
            UUID.randomUUID(),
            course,
            UUID.randomUUID(),
            UUID.randomUUID(),
            3,
            5,
            OffsetDateTime.now());
    when(proposals.pendingForCourse(course)).thenReturn(List.of(proposal));
    assertThat(service.pendingForCourse(course)).containsExactly(proposal);
  }
}
