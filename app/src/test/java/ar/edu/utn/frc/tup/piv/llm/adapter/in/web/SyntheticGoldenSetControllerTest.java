package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class SyntheticGoldenSetControllerTest {
  @Test
  void authorizesTeacherAndReturnsAcceptedSyntheticProposalJob() {
    var service = mock(SyntheticGoldenSetProposalService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new SyntheticGoldenSetController(service, auth, courses);

    UUID courseId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);

    var mapper = new ObjectMapper();
    var proposal =
        new SyntheticGoldenSetProposalService.SyntheticCaseProposal(
            UUID.randomUUID(),
            mapper.createArrayNode(),
            mapper.createObjectNode(),
            "Generador Asistido / LLM",
            "DRAFT");
    var jobResult =
        new SyntheticGoldenSetProposalService.SyntheticProposalResult(
            UUID.randomUUID(), "COMPLETED", List.of(proposal));
    when(service.propose(courseId, 2)).thenReturn(jobResult);

    var response =
        controller.propose(courseId, null, new SyntheticGoldenSetController.ProposeRequest(2));

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    assertThat(response.getBody().items()).hasSize(1);
    assertThat(response.getBody().items().get(0).author()).isEqualTo("Generador Asistido / LLM");
    verify(courses).requireCourseMutation(courseId, actor);
  }

  @Test
  void aReadOnlyTeacherCannotRequestSyntheticProposals() {
    var service = mock(SyntheticGoldenSetProposalService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var controller = new SyntheticGoldenSetController(service, auth, readOnlyTeacher());
    UUID courseId = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));

    assertWriteForbidden(
        () -> controller.propose(courseId, null, new SyntheticGoldenSetController.ProposeRequest(2)));
    verify(service, never()).propose(any(), anyInt());
  }
}
