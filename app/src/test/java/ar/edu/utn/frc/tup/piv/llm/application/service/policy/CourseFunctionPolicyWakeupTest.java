package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseFunctionPolicyWakeupTest {
  @Test
  void changesAndImmediateRemovalWakeHeldJobs() {
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    var scope = new OrganizationScopeContext();
    var ownership = mock(PersonalKeyOrganization.class);
    var courses = mock(CourseFunctionPolicyPort.class);
    var orgPolicies = mock(FunctionPolicyPort.class);
    var wakeup = mock(AiHoldWakeup.class);
    var ports = new FunctionPolicyAvailabilityPorts(mock(FunctionModelAssignmentPort.class),
        mock(ModelCandidateChainPort.class), scope);
    var service = new CourseFunctionPolicyAdminService(new CourseFunctionPolicyDependencies(courses, orgPolicies,
        mock(FunctionPolicyHistoryPort.class), mock(FunctionPolicyImpactPort.class), ownership, ports,
        Clock.systemUTC()));
    service.setWakeup(wakeup);
    var policy = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
    var exception = new CourseFunctionPolicyException(org, course, ModelFunction.TUTOR, policy, true, false,
        null, null, null);
    when(ownership.organizationOfCourse(course)).thenReturn(Optional.of(org));
    when(courses.findAny(org, course, ModelFunction.TUTOR)).thenReturn(Optional.empty());
    when(courses.find(org, course, ModelFunction.TUTOR)).thenReturn(Optional.of(exception));
    when(orgPolicies.find(org, ModelFunction.TUTOR)).thenReturn(Optional.empty());
    when(courses.save(any(), any(), anyInt())).thenReturn(exception);
    when(courses.remove(any())).thenReturn(exception);
    try (var ignored = scope.bindOrganization(org)) {
      var change = new FunctionPolicyAdminService.Change(FunctionMode.ORGANIZATION, null, false, null, null,
          null, false, "reason");
      service.change(new CourseFunctionPolicyAdminService.CourseChange(org, course, ModelFunction.TUTOR,
          change, org, 0));
      service.remove(org, course, ModelFunction.TUTOR,
          new CourseFunctionPolicyAdminService.Removal("reason", null, 0, false, org));
    }
    verify(wakeup, times(2)).review();
  }
}
