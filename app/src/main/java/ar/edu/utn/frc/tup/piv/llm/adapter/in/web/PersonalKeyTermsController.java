package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyTerms;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Términos de uso de datos que el docente acepta al activar su key personal
 * (decisión 10). */
@RestController
@RequestMapping("${app.api.private-path}/personal-keys")
public class PersonalKeyTermsController {
  /** Versión vigente de los términos y su texto. */
  private final PersonalKeyTerms termsService;

  /** @param termsParam términos vigentes */
  public PersonalKeyTermsController(PersonalKeyTerms termsParam) {
    this.termsService = termsParam;
  }

  /** @return la versión vigente y su texto: la que hay que enviar en {@code
   * accept_terms_version} */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/terms")
  public TermsView terms() {
    GatewayUserSupport.requireHumanAccount();
    var current = termsService.current();
    return new TermsView(current.version(), current.text());
  }

  /** @param version versión vigente, por ejemplo {@code v1}
   * @param text texto de los términos */
  public record TermsView(String version, String text) { }
}
