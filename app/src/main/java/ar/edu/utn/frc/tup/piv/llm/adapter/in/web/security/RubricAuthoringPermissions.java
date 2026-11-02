package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import org.springframework.stereotype.Component;

/** La confirmación de una rúbrica asistida crea rúbrica y golden set además de
 * la calibración que exige su anotación: la persona necesita los tres códigos,
 * con la misma regla de roles que esas rutas tienen en develop. */
@Component
public class RubricAuthoringPermissions {
  /** Escritura de rúbricas. */
  public static final String RUBRIC_WRITE = "llm.rubric.write";
  /** Escritura de golden sets. */
  public static final String GOLDEN_SET_WRITE = "llm.golden-set.write";
  /** Roles que tienen los códigos mientras el starter no aplica el catálogo. */
  private static final String[] LEGACY_ROLES = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE,
      TEACHER_ROLE, DOCENTE_ROLE};

  /** Evaluador de permisos del starter. */
  private final PermissionEvaluator evaluator;
  /** Cabeceras de identidad del starter. */
  private final AuthzProperties properties;

  /** @param evaluatorParam evaluador de permisos del starter
   * @param propertiesParam cabeceras de identidad del starter */
  public RubricAuthoringPermissions(PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /** Exige escribir rúbricas y golden sets a la persona que confirma.
   * @throws ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException 403 */
  public void requireRubricAndGoldenSetWrite() {
    var identity = AuthzIdentity.current(properties.getHeaders());
    evaluator.require(identity, RUBRIC_WRITE, LEGACY_ROLES);
    evaluator.require(identity, GOLDEN_SET_WRITE, LEGACY_ROLES);
  }
}
