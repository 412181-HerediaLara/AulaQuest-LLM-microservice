package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.Resolution;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.LevelState;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.PolicyView;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StudentKeyCourseViewServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final CourseStudentKeyPolicyService policyService = mock(CourseStudentKeyPolicyService.class);
  private final StudentKeyRouting routing = mock(StudentKeyRouting.class);
  private StudentKeyCourseViewService service;

  @BeforeEach
  void wire() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    var owners = mock(CourseOrganizationQueryPort.class);
    when(owners.find(COURSE)).thenReturn(Optional.of(ORG));
    var memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));
    when(policies.find(ORG, COURSE)).thenReturn(Optional.empty());
    when(routing.resolve(any())).thenReturn(new Resolution(NextTurnSource.SYSTEM, null, List.of(), null));
    service = new StudentKeyCourseViewService(organizations, owners, memberships, policies, routing, policyService,
        mock(StudentKeyCatalog.class));
  }

  @Test
  void organizationOffShowsSystemOnly() {
    when(policyService.view(COURSE)).thenReturn(new PolicyView(COURSE, false, null, List.of(), List.of(), List.of(),
        List.of(new LevelState("SOCRATIC_TUTOR", "tutor", true, null, false),
            new LevelState("ASSISTED", "code_agent", true, null, false),
            new LevelState("AGENT", "code_agent", true, null, false)),
        false, null));

    var view = service.view(STUDENT, List.of(COURSE), CallerIdentity.ofUser(STUDENT, null, null));

    assertThat(view.courses()).hasSize(1);
    var course = view.courses().get(0);
    assertThat(course.practiceMode()).isEqualTo("SYSTEM_ONLY");
    assertThat(course.byokAvailable()).isFalse();
    assertThat(course.admittedProviders()).isEmpty();
    assertThat(course.levels()).noneMatch(level -> level.byokApplicable());
  }
}
