package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.InstitutionalOfferService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** La calibración institucional ofrecida al curso y la decisión de su docente. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/institutional-calibration")
public class CourseInstitutionalOfferController {
  /** Decisión de aceptar. */
  private static final String ACCEPTED = "ACCEPTED";
  /** Decisión de rechazar. */
  private static final String REJECTED = "REJECTED";

  /** Oferta y decisiones. */
  private final InstitutionalOfferService offers;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param offersParam oferta y decisiones
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso */
  public CourseInstitutionalOfferController(InstitutionalOfferService offersParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.offers = offersParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** @param courseId curso
   * @return la plantilla vigente y lo que decidió el curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/offer")
  public OfferResponse offer(@PathVariable UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return OfferResponse.from(offers.offer(courseId));
  }

  /** @param courseId curso
   * @param request decisión y plantilla sobre la que decide
   * @return la oferta con la decisión guardada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE,
          DOCENTE_ROLE})
  @PutMapping("/decision")
  public OfferResponse decide(@PathVariable UUID courseId, @RequestBody DecisionRequest request) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    if (request == null || !(ACCEPTED.equals(request.decision()) || REJECTED.equals(request.decision()))) {
      throw CatalogCodes.unprocessable("La decisión debe ser ACCEPTED o REJECTED", "decision",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", ACCEPTED + "," + REJECTED));
    }
    if (request.rubricVersionId() == null) {
      throw CatalogCodes.unprocessable("Falta la plantilla sobre la que se decide", "rubric_version_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return OfferResponse.from(offers.decide(courseId, request.rubricVersionId(), ACCEPTED.equals(request.decision()),
        actor));
  }

  /** @param decision ACCEPTED o REJECTED
   * @param rubricVersionId plantilla vigente que se acepta o rechaza */
  public record DecisionRequest(String decision, @JsonProperty("rubric_version_id") UUID rubricVersionId) { }

  /** @param rubricVersionId plantilla vigente, o {@code null} sin perfil
   * @param status NONE, PENDING, ACCEPTED o REJECTED
   * @param decidedAt cuándo decidió el curso, o {@code null} */
  public record OfferResponse(@JsonProperty("rubric_version_id") UUID rubricVersionId, String status,
      @JsonProperty("decided_at") Instant decidedAt) {
    static OfferResponse from(InstitutionalOfferService.Offer offer) {
      return new OfferResponse(offer.rubricVersionId(), offer.status().name(), offer.decidedAt());
    }
  }
}
