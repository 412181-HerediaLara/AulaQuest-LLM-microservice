package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThat;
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
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CourseFunctionPolicyAdminServiceTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private final UUID org = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final OrganizationScopeContext scope = new OrganizationScopeContext();
  private final PersonalKeyOrganization ownership = mock(PersonalKeyOrganization.class);
  private final CourseFunctionPolicyPort courses = mock(CourseFunctionPolicyPort.class);
  private final FunctionAvailabilityPolicy current = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR,
      FunctionMode.TEACHER_KEY_ONLY, true, new BigDecimal("0.01"), FallbackCapPeriod.MONTH, 72,
      null, 1, actor, NOW);
  private final CourseFunctionPolicyException existing = new CourseFunctionPolicyException(org, course,
      ModelFunction.TUTOR, current, true, false, null, null, null);
  private final CourseFunctionPolicyDependencies dependencies = new CourseFunctionPolicyDependencies(courses,
      mock(FunctionPolicyPort.class), mock(FunctionPolicyHistoryPort.class), mock(FunctionPolicyImpactPort.class),
      ownership, new FunctionPolicyAvailabilityPorts(mock(FunctionModelAssignmentPort.class),
          mock(ModelCandidateChainPort.class), scope), Clock.fixed(NOW, ZoneOffset.UTC));
  private final CourseFunctionPolicyAdminService service = new CourseFunctionPolicyAdminService(dependencies);

  CourseFunctionPolicyAdminServiceTest() {
    when(ownership.organizationOfCourse(any())).thenReturn(Optional.of(org));
    when(courses.findAny(org, course, ModelFunction.TUTOR)).thenReturn(Optional.of(existing));
    when(courses.schedule(any())).thenReturn(existing);
    when(courses.save(any(), any(), anyInt())).thenReturn(existing);
  }

  @Test
  void scheduledChangeKeepsCurrentFallback() {
    try (var ignored = scope.bindOrganization(org)) {
      service.change(new CourseFunctionPolicyAdminService.CourseChange(org, course, ModelFunction.TUTOR,
          change(null), actor, 1));
    }
    var saved = ArgumentCaptor.forClass(CourseFunctionPolicyPort.Schedule.class);
    verify(courses).schedule(saved.capture());
    assertFallbackKept(saved.getValue().policy());
    assertThat(saved.getValue().pending().mode()).isEqualTo(FunctionMode.OFF);
  }

  @Test
  void immediateChangeReplacesFallback() {
    try (var ignored = scope.bindOrganization(org)) {
      service.change(new CourseFunctionPolicyAdminService.CourseChange(org, course, ModelFunction.TUTOR,
          change(NOW), actor, 1));
    }
    var saved = ArgumentCaptor.forClass(FunctionAvailabilityPolicy.class);
    verify(courses).save(any(), saved.capture(), anyInt());
    assertThat(saved.getValue().fallbackToOrganization()).isFalse();
    assertThat(saved.getValue().fallbackCapUsd()).isNull();
    assertThat(saved.getValue().fallbackCapPeriod()).isNull();
  }

  @Test
  void bulkScheduledChangesKeepEachCoursesFallback() {
    UUID second = UUID.randomUUID();
    var secondPolicy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY,
        true, new BigDecimal("2"), FallbackCapPeriod.WEEK, 72, null, 1, actor, NOW);
    var secondException = new CourseFunctionPolicyException(org, second, ModelFunction.TUTOR, secondPolicy,
        true, false, null, null, null);
    when(courses.findAny(org, second, ModelFunction.TUTOR)).thenReturn(Optional.of(secondException));
    var bulk = new CourseFunctionPolicyBulkAdminService(service, dependencies);
    try (var ignored = scope.bindOrganization(org)) {
      bulk.change(new CourseFunctionPolicyAdminService.BulkChange(org, List.of(course, second), ModelFunction.TUTOR,
          change(null), Map.of(course, 1, second, 1), actor));
    }
    var saved = ArgumentCaptor.forClass(CourseFunctionPolicyPort.Schedule.class);
    verify(courses, times(2)).schedule(saved.capture());
    assertFallbackKept(saved.getAllValues().getFirst().policy());
    var other = saved.getAllValues().getLast().policy();
    assertThat(other.fallbackToOrganization()).isTrue();
    assertThat(other.fallbackCapUsd()).isEqualByComparingTo("2");
    assertThat(other.fallbackCapPeriod()).isEqualTo(FallbackCapPeriod.WEEK);
  }

  private static FunctionPolicyAdminService.Change change(Instant effective) {
    return new FunctionPolicyAdminService.Change(FunctionMode.OFF, effective, false, null, null, null, false, "reason");
  }

  private static void assertFallbackKept(FunctionAvailabilityPolicy policy) {
    assertThat(policy.fallbackToOrganization()).isTrue();
    assertThat(policy.fallbackCapUsd()).isEqualByComparingTo("0.01");
    assertThat(policy.fallbackCapPeriod()).isEqualTo(FallbackCapPeriod.MONTH);
    assertThat(policy.aiHoldHours()).isEqualTo(72);
  }
}
