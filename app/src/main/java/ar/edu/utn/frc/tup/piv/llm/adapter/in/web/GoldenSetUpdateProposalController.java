package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetUpdateProposalService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta de propuestas de actualización de golden-set. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-set-update-proposals")
public class GoldenSetUpdateProposalController {
  /** Consulta propuestas de actualización de golden set generadas
   * automáticamente. */
  private final GoldenSetUpdateProposalService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam servicio de propuestas de actualización de golden set.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public GoldenSetUpdateProposalController(
      GoldenSetUpdateProposalService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista las propuestas de actualización de golden set pendientes de revisión
   * del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return propuestas pendientes del curso. */
  @GetMapping
  public List<GoldenSetUpdateProposal> pending(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return service.pendingForCourse(courseId);
  }
}
