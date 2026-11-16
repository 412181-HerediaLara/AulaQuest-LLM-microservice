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
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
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
    when(queries.student(scope, student)).thenReturn(new CreditEconomyQueryPort.Student(course, student, "MANAGED", "CREDITS_V1",
        new CreditEconomyQueryPort.Balance("1000.000", "300.000", "200.000", "500.000", "100.000"),
        new CreditEconomyQueryPort.Acquired("500.000", "100.000", "100.000", "300.000", "400.000"),
        new CreditEconomyQueryPort.Restrictions("400.000", "300.000", "BACKING_INVALID", "400.000"),
        new CreditEconomyQueryPort.Reduction("800.000", "200.000"), List.of(), List.of()));
    when(queries.history(scope, student)).thenReturn(List.of());
    var mvc = MockMvcBuilders.standaloneSetup(new CreditEconomyController(guard, queries)).build();
    mvc.perform(get("/api/llm/v2/credits/courses/" + course + "/me").param("student", UUID.randomUUID().toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.student_id").value(student.toString()))
        .andExpect(jsonPath("$.mode").value("MANAGED"))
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

  @Test
  void teacherViewOfAStudentCarriesTheTrackingModeOfTheSameSnapshot() throws Exception {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    var scope = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    var guard = mock(CreditEconomyAuthorization.class);
    var queries = mock(CreditEconomyQueryPort.class);
    when(guard.require(course, "llm.budget.read", Membership.TEACHER_OR_ADMIN)).thenReturn(
        new CreditEconomyAuthorization.Access(scope, CallerIdentity.ofUser(UUID.randomUUID(), "request", null)));
    when(queries.student(scope, student)).thenReturn(new CreditEconomyQueryPort.Student(course, student, "TRACKING",
        "CREDITS_V1", new CreditEconomyQueryPort.Balance("0.000", "0.000", "0.000", "0.000", "0.000"),
        new CreditEconomyQueryPort.Acquired("0.000", "0.000", "0.000", "0.000", "0.000"),
        new CreditEconomyQueryPort.Restrictions("0.000", "0.000", null, "0.000"),
        new CreditEconomyQueryPort.Reduction("0.000", "0.000"), List.of(), List.of()));
    var mvc = MockMvcBuilders.standaloneSetup(new CreditEconomyController(guard, queries)).build();
    mvc.perform(get("/api/llm/v2/credits/courses/" + course + "/students/" + student))
        .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("TRACKING"))
        .andExpect(jsonPath("$.student_id").value(student.toString()))
        .andExpect(jsonPath("$.policy_version").value("CREDITS_V1"));
    verify(queries).student(scope, student);
  }

  @Test
  void ownHistoryExposesFunctionalDomainAndExplicitNullEvenWithNonNullInclusion() throws Exception {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    var scope = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    var guard = mock(CreditEconomyAuthorization.class);
    var queries = mock(CreditEconomyQueryPort.class);
    when(guard.require(course, "llm.my-budget.read", Membership.SELF)).thenReturn(
        new CreditEconomyAuthorization.Access(scope, CallerIdentity.ofUser(student, "request", null)));
    Instant at = Instant.parse("2026-11-01T12:00:00Z");
    when(queries.history(scope, student)).thenReturn(List.of(
        new CreditEconomyQueryPort.Movement(UUID.randomUUID(), "LEGACY_TRACKING", "CONSUMPTION", "-700.000", at, "evaluator"),
        new CreditEconomyQueryPort.Movement(UUID.randomUUID(), "STUDENT_ALLOCATION", "ALLOCATION", "5000.000", at, null)));
    var json = new ObjectMapper().findAndRegisterModules().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    var mvc = MockMvcBuilders.standaloneSetup(new CreditEconomyController(guard, queries))
        .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
    mvc.perform(get("/api/llm/v2/credits/courses/" + course + "/me/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$[0].domain").value("evaluator"))
        .andExpect(jsonPath("$[0].dimension").value("CONSUMPTION"))
        .andExpect(jsonPath("$[1].domain").value(Matchers.nullValue()))
        .andExpect(jsonPath("$[1]", Matchers.hasKey("domain")));
  }
}
