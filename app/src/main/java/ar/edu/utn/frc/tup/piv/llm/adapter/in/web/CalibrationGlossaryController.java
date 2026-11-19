package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGlossary;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Glosario único del docente, en el idioma que pide el wizard.
 * Es el texto que viaja en el paquete de la IA.
 * Mismos permisos que leer la calibración. */
@RestController
public class CalibrationGlossaryController {

  /** Permiso de lectura de calibración. */
  private static final String AUTHZ_PERMISSION_LLM_CALIBRATION_READ = "llm.calibrations.read";
  /** Encabezado de correlación HTTP. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Encabezado de contexto W3C. */
  private static final String TRACEPARENT_HEADER = "traceparent";

  /** Glosario versionado. */
  private final TeacherGlossary terms;

  /** @param glossaryParam glosario versionado */
  public CalibrationGlossaryController(TeacherGlossary glossaryParam) {
    this.terms = glossaryParam;
  }

  /** Un término del glosario en el idioma pedido.
   * @param id identificador estable
   * @param name nombre en lenguaje docente
   * @param brief explicación de un renglón
   * @param extended explicación ampliada */
  public record GlossaryTermResponse(String id, String name, String brief, String extended) { }

  /** El glosario en un idioma.
   * @param lang idioma de los textos
   * @param version versión del recurso
   * @param terms términos */
  public record GlossaryResponse(String lang, int version, List<GlossaryTermResponse> terms) { }

  /**
   * Glosario del docente.
   * @param lang idioma: es, en o pt (por defecto es)
   * @param requestId correlación de la petición
   * @param traceparent contexto W3C
   * @return los términos en ese idioma
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("${app.api.private-path}/calibration-glossary")
  public GlossaryResponse glossary(
      @RequestParam(value = "lang", required = false) String lang,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    HumanPrincipalSupport.requireUser();
    TeacherGlossary.Entries entries = terms.entries(lang).orElseThrow(() -> ProblemDetailsFactory.invalidFields(
        "El idioma pedido no es válido; usá es, en o pt",
        List.of(ProblemDetailsFactory.validationError("lang", LlmErrorCode.VALIDATION_INVALID_VALUE))));
    return new GlossaryResponse(entries.lang(), entries.version(), entries.terms().stream()
        .map(term -> new GlossaryTermResponse(term.id(), term.name(), term.brief(), term.extended())).toList());
  }
}
