package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SyntheticGoldenSetControllerTest {
  @Test
  void aReadOnlyTeacherCannotRequestSyntheticProposals() {
    var auth = mock(GoldenSetAuthorization.class);
    var controller = new SyntheticGoldenSetController(auth, readOnlyTeacher());
    UUID courseId = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));

    assertWriteForbidden(() -> controller.propose(courseId, null,
        new SyntheticGoldenSetController.ProposeRequest(2, null, null, List.of())));
  }
}
