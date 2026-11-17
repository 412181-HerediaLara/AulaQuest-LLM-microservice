package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditEconomyResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyQueryPort;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only economic positions; no account initialization or transition. */
@RestController
@ConditionalOnProperty(name = "llm.credits.http-enabled", havingValue = "true")
@RequestMapping("/api/llm/v2/credits/courses/{course}")
public class CreditEconomyController {
  /** Existing teacher budget capability. */
  private static final String BUDGET_READ = "llm.budget.read";
  /** Existing self budget capability. */
  private static final String MY_BUDGET_READ = "llm.my-budget.read";
  /** Fresh contextual authorization. */
  private final CreditEconomyAuthorization authorization;
  /** Consistent projections without credential secrets. */
  private final CreditEconomyQueryPort queries;

  /** @param authorizationParam effective authorization
   * @param queriesParam financial snapshot queries */
  public CreditEconomyController(CreditEconomyAuthorization authorizationParam, CreditEconomyQueryPort queriesParam) {
    authorization = authorizationParam;
    queries = queriesParam;
  }

  /** @param course cohort
   * @return teacher capacity and financial version; an organization ADMIN
   *     reads it without enrollment */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/economy")
  public CreditEconomyResponses.Course economy(@PathVariable UUID course) {
    var access = authorization.require(course, BUDGET_READ, Membership.TEACHER_OR_ADMIN);
    return CreditEconomyResponses.course(queries.course(access.scope()));
  }

  /** @param course cohort
   * @return organization-authorized non-secret sources */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/funding/sources")
  public List<CreditEconomyResponses.Source> sources(@PathVariable UUID course) {
    var access = authorization.require(course, "llm.funding-origin.read", Membership.NONE);
    return queries.sources(access.scope()).stream().map(CreditEconomyResponses.Source::from).toList();
  }

  /** @param course organization-owned cohort
   * @return institutional and teacher contribution components */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/funding/economy")
  public CreditEconomyResponses.Course fundingEconomy(@PathVariable UUID course) {
    var access = authorization.require(course, "llm.funding-origin.read", Membership.NONE);
    return CreditEconomyResponses.course(queries.course(access.scope()));
  }

  /** @param course authorized teaching cohort
   * @return only the caller's own funding requests and states */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/funding/requests/me")
  public List<CreditEconomyResponses.Source> ownRequests(@PathVariable UUID course) {
    var access = authorization.require(course, "llm.funding.request", Membership.READ);
    return queries.sources(access.scope()).stream()
        .filter(source -> "TEACHER".equals(source.kind()) && access.actor().delegatedUserId().equals(source.responsible()))
        .map(CreditEconomyResponses.Source::from).toList();
  }

  /** @param course organization-owned cohort
   * @return configured limits, current utilization and optimistic versions */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/funding/limits")
  public List<CreditEconomyResponses.Policy> limits(@PathVariable UUID course) {
    // Lectura institucional: misma audiencia que fuentes, sin escritura.
    var access = authorization.require(course, "llm.funding-origin.read", Membership.NONE);
    return queries.limits(access.scope()).stream().map(CreditEconomyResponses.Policy::from).toList();
  }

  /** @param course cohort
   * @param student beneficiary within the authorized course
   * @return safe reduction limits and financial rights; teacher of the
   *     cohort or organization ADMIN */
  @RequirePermission(value = BUDGET_READ, sensitive = true,
      legacyRoles = {ADMIN_ROLE, DOCENTE_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE})
  @GetMapping("/students/{student}")
  public CreditEconomyResponses.Student student(@PathVariable UUID course, @PathVariable UUID student) {
    var access = authorization.require(course, BUDGET_READ, Membership.TEACHER_OR_ADMIN);
    return CreditEconomyResponses.Student.from(queries.student(access.scope(), student));
  }

  /** @param course cohort
   * @return authenticated student's own financial position */
  @RequirePermission(value = MY_BUDGET_READ, legacyRoles = {"STUDENT"}, sensitive = true)
  @GetMapping("/me")
  public CreditEconomyResponses.Student mine(@PathVariable UUID course) {
    var access = authorization.require(course, MY_BUDGET_READ, Membership.SELF);
    return CreditEconomyResponses.Student.from(queries.student(access.scope(), access.actor().delegatedUserId()));
  }

  /** @param course cohort
   * @return authenticated student's last one hundred public movements */
  @RequirePermission(value = MY_BUDGET_READ, legacyRoles = {"STUDENT"}, sensitive = true)
  @GetMapping("/me/history")
  public List<CreditEconomyResponses.Movement> history(@PathVariable UUID course) {
    var access = authorization.require(course, MY_BUDGET_READ, Membership.SELF);
    return queries.history(access.scope(), access.actor().delegatedUserId()).stream().map(CreditEconomyResponses.Movement::from).toList();
  }
}
