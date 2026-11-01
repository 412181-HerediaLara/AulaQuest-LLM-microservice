package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CreditEconomyReadHttpTest {
  @Test
  void ownBalanceKeepsAllFinancialMeaningsAndIgnoresClientSuppliedStudent() throws Exception {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    var scope = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    var guard = mock(CreditEconomyAuthorization.class);
    var queries = mock(CreditEconomyQueryPort.class);
    when(guard.require(course, "llm.my-budget.read", Membership.SELF)).thenReturn(
        new CreditEconomyAuthorization.Access(scope, CallerIdentity.ofUser(student, "request", null)));
    when(queries.student(scope, student)).thenReturn(new CreditEconomyQueryPort.Student(course, student, "CREDITS_V1",
        new CreditEconomyQueryPort.Balance("1000.000", "300.000", "200.000", "500.000", "100.000"),
        new CreditEconomyQueryPort.Acquired("500.000", "100.000", "100.000", "300.000", "400.000"),
        new CreditEconomyQueryPort.Restrictions("400.000", "300.000", "BACKING_INVALID"),
        new CreditEconomyQueryPort.Reduction("800.000", "200.000")));
    when(queries.history(scope, student)).thenReturn(List.of());
    var mvc = MockMvcBuilders.standaloneSetup(new CreditEconomyController(guard, queries)).build();
    mvc.perform(get("/api/llm/v2/credits/courses/" + course + "/me").param("student", UUID.randomUUID().toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.student_id").value(student.toString()))
        .andExpect(jsonPath("$.balance.available").value("500.000"))
        .andExpect(jsonPath("$.balance.usable").value("100.000"))
        .andExpect(jsonPath("$.acquired.protected_total").value("400.000"))
        .andExpect(jsonPath("$.restrictions.frozen").value("400.000"))
        .andExpect(jsonPath("$.reduction.minimum_absolute").value("800.000"))
        .andExpect(jsonPath("$.credential").doesNotExist()).andExpect(jsonPath("$.fingerprint").doesNotExist());
    mvc.perform(get("/api/llm/v2/credits/courses/" + course + "/me/history")).andExpect(status().isOk());
    verify(queries).student(scope, student);
    verify(queries).history(scope, student);
  }
}
