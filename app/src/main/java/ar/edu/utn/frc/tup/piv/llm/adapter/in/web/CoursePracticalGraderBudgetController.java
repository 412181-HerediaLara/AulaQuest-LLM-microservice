package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.CoursePracticalGraderBudgetService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The ADMIN of the organization raises or lowers the practical grading
 * budget of one of its courses. */
@RestController
@RequestMapping("${app.api.private-path}/admin/courses/{courseId}/practical-grader-budget")
public class CoursePracticalGraderBudgetController {
  /** Use cases of the budget. */
  private final CoursePracticalGraderBudgetService service;
  /** Base authorization for services. */
  private final GoldenSetAuthorization authorization;
  /** Membership of the course in the organization of the ADMIN. */
  private final CourseAuthorization courses;

  /** @param serviceParam use cases of the budget
   * @param authorizationParam base authorization
   * @param coursesParam course authorization */
  public CoursePracticalGraderBudgetController(CoursePracticalGraderBudgetService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId course of the organization of the ADMIN
   * @return the budget that rules in the course */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public BudgetResponse get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return BudgetResponse.from(service.view(courseId));
  }

  /** @param courseId course of the organization of the ADMIN
   * @param request cap and window to save
   * @return the budget as it stays */
  @RequirePermission(value = "llm.budget-admin.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping
  public BudgetResponse put(@PathVariable UUID courseId, @RequestBody BudgetRequest request) {
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    if (request == null) {
      throw CatalogCodes.unprocessable("The body is required.", "cap_usd", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return BudgetResponse.from(service.replace(courseId, request.capUsd(), request.windowDays(),
        actor.delegatedUserId()));
  }

  /** @param courseId course of the organization of the ADMIN
   * @return the budget that rules after dropping the override (the platform default) */
  @RequirePermission(value = "llm.budget-admin.write", legacyRoles = {ADMIN_ROLE})
  @DeleteMapping
  public BudgetResponse reset(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return BudgetResponse.from(service.reset(courseId));
  }

  /** @param capUsd cap of the course in the window, in USD
   * @param windowDays days the spend is summed over */
  public record BudgetRequest(@JsonProperty("cap_usd") BigDecimal capUsd,
      @JsonProperty("window_days") Integer windowDays) { }

  /** @param capUsd cap that rules in the course, in USD
   * @param windowDays days the spend is summed over
   * @param overridden whether an admin saved it (false = platform default)
   * @param defaultCapUsd platform default cap
   * @param defaultWindowDays platform default window */
  public record BudgetResponse(@JsonProperty("cap_usd") BigDecimal capUsd,
      @JsonProperty("window_days") int windowDays, boolean overridden,
      @JsonProperty("default_cap_usd") BigDecimal defaultCapUsd,
      @JsonProperty("default_window_days") int defaultWindowDays) {
    static BudgetResponse from(CoursePracticalGraderBudgetService.View view) {
      return new BudgetResponse(view.capUsd(), view.windowDays(), view.overridden(), view.defaultCapUsd(),
          view.defaultWindowDays());
    }
  }
}
