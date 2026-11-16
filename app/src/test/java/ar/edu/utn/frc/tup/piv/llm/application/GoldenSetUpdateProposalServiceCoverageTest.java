package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetUpdateProposalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GoldenSetUpdateProposalServiceCoverageTest {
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
