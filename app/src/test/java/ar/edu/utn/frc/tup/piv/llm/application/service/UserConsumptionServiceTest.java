package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

class UserConsumptionServiceTest {

  private static final UUID ADMIN = UUID.fromString("3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID OTHER_COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000002");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final CallerIdentity ACTOR = new CallerIdentity("backoffice-service", ADMIN, "req-1", null);

  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final CourseBudgetPort budgets = mock(CourseBudgetPort.class);
  private final UserConsumptionAuditPort auditLog = mock(UserConsumptionAuditPort.class);
  private final CourseRosterPort roster = mock(CourseRosterPort.class);
  private UserConsumptionService service;

  @BeforeEach
  void setUp() {
    service = new UserConsumptionService(queries, budgets, auditLog, new ObjectMapper(), roster, true);
  }

  private static UserConsumption row(UUID course) {
    return new UserConsumption(USER, course, new BigDecimal("2"), new BigDecimal("0.45"), 38, 9100);
  }

  @Test
  void whileTheViewIsNotEnabledItAnswers404WithoutAuditingOrReading() {
    var disabled = new UserConsumptionService(queries, budgets, auditLog, new ObjectMapper(), roster, false);
    var query = UserQuery.parse("STUDENT", null, null, null, null);

    assertThatThrownBy(() -> disabled.users(query, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            failure -> {
              assertThat(LlmErrorCode.statusOf(failure).value()).isEqualTo(404);
              assertThat(failure.code()).isEqualTo("LLM_CONSUMPTION_VIEW_DISABLED");
            });
    verifyNoInteractions(queries, budgets, auditLog);
  }

  @Test
  void theQueryIsAuditedBeforeAnyDataIsRead() {
    var query = UserQuery.parse("STUDENT", COURSE.toString(), "true", "1", "10");
    when(queries.userCandidates(query)).thenReturn(List.of());

    service.users(query, ACTOR);

    var order = inOrder(auditLog, queries);
    order.verify(auditLog).record(eq("consumption.users.queried"), eq("ai-consumption-users"), any(UUID.class), eq(ACTOR), anyString());
    order.verify(queries).userCandidates(query);
  }

  @Test
  void theAuditCarriesTheFiltersButNotTheResult() {
    var query = UserQuery.parse("PROFESSOR", null, null, null, null);
    when(queries.userCandidates(query)).thenReturn(List.of(row(COURSE)));
    when(budgets.poolsOf(any())).thenReturn(Map.of());
    when(roster.rolesOf(COURSE, ACTOR)).thenReturn(Map.of(USER, "PROFESSOR"));

    service.users(query, ACTOR);

    var details = ArgumentCaptor.forClass(String.class);
    verify(auditLog).record(anyString(), anyString(), any(UUID.class), eq(ACTOR), details.capture());
    assertThat(details.getValue())
        .contains("\"role\":\"PROFESSOR\"")
        .contains("\"course_cohort_id\":null")
        .contains("\"include_non_ai\":false")
        .contains("\"size\":20")
        .doesNotContain(USER.toString())
        .doesNotContain("0.45");
  }

  @Test
  void ifTheAuditCannotBeWrittenNoDataIsRead() {
    var query = UserQuery.parse("STUDENT", null, null, null, null);
    doThrow(new DataAccessResourceFailureException("base caida"))
        .when(auditLog)
        .record(anyString(), anyString(), any(UUID.class), any(), anyString());

    assertThatThrownBy(() -> service.users(query, ACTOR))
        .isInstanceOf(DataAccessResourceFailureException.class);
    verify(queries, never()).userCandidates(any());
    verifyNoInteractions(budgets);
  }

  @Test
  void eachCourseOnThePageGetsItsPoolAndTheOnesWithoutBudgetGetZero() {
    var query = UserQuery.parse("STUDENT", null, null, null, null);
    when(queries.userCandidates(query))
        .thenReturn(List.of(row(COURSE), row(OTHER_COURSE), row(COURSE)));
    when(roster.rolesOf(any(), eq(ACTOR))).thenReturn(Map.of(USER, "STUDENT"));
    when(budgets.poolsOf(any()))
        .thenReturn(Map.of(COURSE, new CoursePool(new BigDecimal("10"), new BigDecimal("6.4"))));

    var result = service.users(query, ACTOR);

    assertThat(result.pools()).containsOnlyKeys(COURSE, OTHER_COURSE);
    assertThat(result.pools().get(COURSE).availableUsd()).isEqualByComparingTo("3.6");
    assertThat(result.pools().get(OTHER_COURSE).totalUsd()).isEqualByComparingTo("0");
  }

  @Test
  void anEmptyPageDoesNotAskForAnyPool() {
    var query = UserQuery.parse("STUDENT", null, null, null, null);
    when(queries.userCandidates(query)).thenReturn(List.of());

    var result = service.users(query, ACTOR);

    assertThat(result.pools()).isEmpty();
    verifyNoInteractions(budgets);
  }

  @Test
  void resolvesRealRoleBeforeCountingAndPagingWithoutInferringItFromAllocation() {
    UUID teacher = UUID.randomUUID();
    UUID unknown = UUID.randomUUID();
    var allocatedTeacher = new UserConsumption(teacher, COURSE, new BigDecimal("9"), BigDecimal.ONE, 3, 10);
    var unclassified = new UserConsumption(unknown, COURSE, BigDecimal.TEN, BigDecimal.ONE, 2, 10);
    when(queries.userCandidates(any())).thenReturn(List.of(allocatedTeacher, unclassified, row(COURSE), row(OTHER_COURSE)));
    when(roster.rolesOf(COURSE, ACTOR))
        .thenReturn(Map.of(teacher, "TEACHER", unknown, "OTHER", USER, "ALUMNO"));
    when(roster.rolesOf(OTHER_COURSE, ACTOR)).thenReturn(Map.of(USER, "STUDENT"));
    when(budgets.poolsOf(any())).thenReturn(Map.of());

    var result = service.users(UserQuery.parse("STUDENT", null, null, "1", "1"), ACTOR);

    assertThat(result.page().totalItems()).isEqualTo(2);
    assertThat(result.page().items()).containsExactly(row(OTHER_COURSE));
  }

  @Test
  void coursesIsAskedOncePerCohortNotOncePerUser() {
    List<UserConsumption> rows = new ArrayList<>();
    Map<UUID, String> students = new HashMap<>();
    for (int i = 0; i < 300; i++) {
      UUID student = UUID.randomUUID();
      students.put(student, "STUDENT");
      rows.add(new UserConsumption(student, COURSE, BigDecimal.ONE, BigDecimal.ONE, 1, 1));
    }
    rows.add(row(OTHER_COURSE));
    when(queries.userCandidates(any())).thenReturn(rows);
    when(roster.rolesOf(COURSE, ACTOR)).thenReturn(students);
    when(roster.rolesOf(OTHER_COURSE, ACTOR)).thenReturn(Map.of(USER, "STUDENT"));
    when(budgets.poolsOf(any())).thenReturn(Map.of());

    var result = service.users(UserQuery.parse("STUDENT", null, null, "1", "20"), ACTOR);

    assertThat(result.page().totalItems()).isEqualTo(301);
    assertThat(result.page().items()).hasSize(20);
    verify(roster, times(1)).rolesOf(COURSE, ACTOR);
    verify(roster, times(1)).rolesOf(OTHER_COURSE, ACTOR);
  }

  @Test
  void aFormerMemberOrAnInactiveCohortIsLeftOutWithoutBreakingThePage() {
    UUID former = UUID.randomUUID();
    var formerRow = new UserConsumption(former, COURSE, BigDecimal.ZERO, new BigDecimal("3"), 5, 50);
    when(queries.userCandidates(any())).thenReturn(List.of(formerRow, row(COURSE), row(OTHER_COURSE)));
    when(roster.rolesOf(COURSE, ACTOR)).thenReturn(Map.of(USER, "STUDENT"));
    when(roster.rolesOf(OTHER_COURSE, ACTOR)).thenReturn(Map.of());
    when(budgets.poolsOf(any())).thenReturn(Map.of());

    var students = service.users(UserQuery.parse("STUDENT", null, null, null, null), ACTOR);
    var professors = service.users(UserQuery.parse("PROFESSOR", null, null, null, null), ACTOR);

    assertThat(students.page().items()).containsExactly(row(COURSE));
    assertThat(students.page().totalItems()).isEqualTo(1);
    assertThat(professors.page().items()).isEmpty();
  }

  @Test
  void coursesFailureIsNotReportedAsAnEmptySuccessfulPage() {
    when(queries.userCandidates(any())).thenReturn(List.of(row(COURSE)));
    when(roster.rolesOf(COURSE, ACTOR))
        .thenThrow(ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes.unavailable(
            "Courses no disponible", "courses", null));
    assertThatThrownBy(() -> service.users(UserQuery.parse("STUDENT", null, null, null, null), ACTOR))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(budgets);
  }

}
