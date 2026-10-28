package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.DeferredEvaluationSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeferredEvaluationSummaryService;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Course-scoped operational summary kept separate from F5's resume controller. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class DeferredEvaluationSummaryController {
  /** Aggregate summary read model. */
  private final DeferredEvaluationSummaryService summary;
  /** Trusted gateway identity resolver. */
  private final GoldenSetAuthorization identity;
  /** Active course teacher authorizer. */
  private final CourseAuthorization courses;
  /** @param summaryParam summary read model
   * @param identityParam trusted gateway identity resolver
   * @param coursesParam active course teacher authorizer */
  public DeferredEvaluationSummaryController(
      DeferredEvaluationSummaryService summaryParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this.summary = summaryParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** @param courseId course-cohort to summarize
   * @return aggregate state of the deferred queue */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.evaluation.read", legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR", "STUDENT"})
  @GetMapping("/deferred-evaluation-summary")
  public DeferredEvaluationSummaryResponse summarize(@PathVariable UUID courseId) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    boolean adminRole =
        GatewayIdentitySupport.detailsOf(authentication).userRoles().contains("ADMIN");
    if (adminRole) {
      identity.requireHumanAdmin();
    } else {
      var actor = identity.requireHumanTeacher();
      courses.requireCourseTeacher(courseId, actor);
    }
    return DeferredEvaluationSummaryResponse.from(summary.summarize(courseId));
  }
}
