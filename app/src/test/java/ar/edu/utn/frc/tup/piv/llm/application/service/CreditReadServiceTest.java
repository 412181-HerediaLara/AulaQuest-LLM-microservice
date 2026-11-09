package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditCallQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

/** No se expone información cuando fallan membresía, almacenamiento o auditoría obligatoria. */
class CreditReadServiceTest {
  private final CreditQueryPort queries = mock(CreditQueryPort.class);
  private final CreditCallQueryPort calls = mock(CreditCallQueryPort.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final AuditLoggingPort audit = mock(AuditLoggingPort.class);
  private final CreditReadService service = new CreditReadService(queries, calls, memberships, audit,
      ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope(),
      course -> java.util.Optional.of(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = CallerIdentity.ofUser(student, "request", null);
  private final ConsumptionFilter period = new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 23), true);

  @Test
  void deniedMembershipOrInvalidInternalIdentityNeverQueriesFinancialData() {
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "INACTIVE"));
    assertThatThrownBy(() -> service.mine(course, actor, period)).isInstanceOf(CodedException.class);
    var foreign = new CreditHistoryQuery(course, UUID.randomUUID(), CreditHistoryQuery.View.MOVEMENTS, null,
        new CreditHistoryQuery.Page(null, 20), new CreditHistoryQuery.References(null, null));
    assertThatThrownBy(() -> service.myHistory(foreign, actor)).isInstanceOf(EconomicFailure.class);
    var events = new CreditHistoryQuery(course, student, CreditHistoryQuery.View.EVENTS, null, new CreditHistoryQuery.Page(null,
        20), new CreditHistoryQuery.References(null, null));
    assertThatThrownBy(() -> service.myHistory(events, actor)).isInstanceOf(EconomicFailure.class);
    verifyNoInteractions(queries, calls, audit);
  }

  @Test
  void eachAdministrativeReadFailsClosedWhenAuditFails() {
    doThrow(new DataAccessResourceFailureException("fixture"))
        .when(audit).record(anyString(), anyString(), any(), any(), anyString());
    var account = new CreditReadModel.Account(course, student);
    var history = new CreditHistoryQuery(course, student, CreditHistoryQuery.View.MOVEMENTS, null, new CreditHistoryQuery.Page(null,
        20), new CreditHistoryQuery.References(null, null));
    var physical = new CreditCallQuery(period, Map.of(), null, 20);
    assertThatThrownBy(() -> service.auditAdministrativePolicy(actor)).isInstanceOf(EconomicFailure.class);
    assertThatThrownBy(() -> service.administrative(account, period, actor)).isInstanceOf(EconomicFailure.class);
    assertThatThrownBy(() -> service.administrativeHistory(history, actor)).isInstanceOf(EconomicFailure.class);
    assertThatThrownBy(() -> service.administrativeCalls(physical, actor)).isInstanceOf(EconomicFailure.class);
    verifyNoInteractions(memberships);
  }

  @Test
  void policyReadAuditsStableResourceAndIdentityWithoutReadingAccountsOrCourses() {
    service.auditAdministrativePolicy(actor);
    service.auditAdministrativePolicy(actor);
    var resources = ArgumentCaptor.forClass(UUID.class);
    verify(audit, times(2)).record(eq("AI_CREDIT_POLICY_VIEWED"), eq("ai-credit-policy"), resources.capture(),
        eq(actor), eq("{\"policy_version\":\"CREDITS_V1\"}"));
    assertThat(resources.getAllValues()).doesNotContainNull().containsOnly(resources.getValue());
    verifyNoInteractions(queries, calls, memberships);
  }

  @Test
  void storageFailureIsPropagatedAndSuccessfulOwnHistoryUsesTheAuthorizedAccount() {
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));
    var unavailable = new DataAccessResourceFailureException("fixture");
    when(queries.summary(any(), any())).thenThrow(unavailable);
    assertThatThrownBy(() -> service.mine(course, actor, period)).isSameAs(unavailable);
    var history = new CreditHistoryQuery(course, student, CreditHistoryQuery.View.MOVEMENTS, null, new CreditHistoryQuery.Page(null,
        20), new CreditHistoryQuery.References(null, null));
    var expected = mock(CreditReadModel.History.class);
    when(queries.history(history)).thenReturn(expected);
    assertThat(service.myHistory(history, actor)).isSameAs(expected);
    verifyNoInteractions(audit, calls);
  }
}
