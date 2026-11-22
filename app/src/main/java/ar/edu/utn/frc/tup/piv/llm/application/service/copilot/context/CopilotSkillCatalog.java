package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogQuery;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.CatalogSkill;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Catálogo de skills que ve el docente delegado de un turno y reglas con las
 * que se validan sus skills: solo versiones AVAILABLE, públicas o propias. Es
 * la única lectura del catálogo del copiloto: el contexto del prompt y la
 * validación del parche salen de la misma lista. Sin {@code @Service}: la
 * configuración del copiloto lo cablea.
 */
public class CopilotSkillCatalog {

  /** Registro de la clase, sin datos del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotSkillCatalog.class);

  /** Visibilidad pública del catálogo. */
  private static final String PUBLIC = "PUBLIC";
  /** Visibilidad privada: solo la ve su autor. */
  private static final String PRIVATE = "PRIVATE";
  /** Alcance del catálogo global de la organización. */
  private static final String GLOBAL = "GLOBAL_PUBLIC";
  /** Alcance de las skills propias del docente. */
  private static final String OWN = "OWN";

  /** Catálogo versionado de skills. */
  private final SkillCatalogPort catalog;
  /** Skills que rigen al curso o al desafío, igual que para el evaluador. */
  private final EvaluatorSkillDirectivePort directives;
  /** Sanitizador de Markdown: el mismo que usa el alta de una skill. */
  private final SkillMarkdownSanitizer sanitizer;
  /** Topes de una skill: los mismos del alta. */
  private final SkillContextLimits skillLimits;

  /**
   * @param catalogParam catálogo versionado
   * @param directivesParam skills que rigen al curso o al desafío
   * @param sanitizerParam sanitizador de Markdown del alta de skills
   * @param skillLimitsParam topes de contexto de una skill
   */
  public CopilotSkillCatalog(SkillCatalogPort catalogParam, EvaluatorSkillDirectivePort directivesParam,
      SkillMarkdownSanitizer sanitizerParam, SkillContextLimits skillLimitsParam) {
    this.catalog = catalogParam;
    this.directives = directivesParam;
    this.sanitizer = sanitizerParam;
    this.skillLimits = skillLimitsParam;
  }

  /**
   * Skills disponibles para el docente: las públicas y las propias, una por
   * clave (la primera versión disponible que devuelve el catálogo).
   * @param teacherUserId docente delegado del turno
   * @return las skills visibles, sin Markdown
   */
  public List<CatalogSkill> visibleTo(UUID teacherUserId) {
    Map<String, CatalogSkill> byKey = new LinkedHashMap<>();
    collect(byKey, new CatalogQuery(null, null, null, PUBLIC, null, null, GLOBAL));
    collect(byKey, new CatalogQuery(null, null, null, PRIVATE, null, teacherUserId, OWN));
    return List.copyOf(byKey.values());
  }

  private void collect(Map<String, CatalogSkill> byKey, CatalogQuery query) {
    for (CatalogEntry entry : catalog.search(query)) {
      if (entry.skillKey() != null) {
        byKey.putIfAbsent(entry.skillKey(), skillOf(entry));
      }
    }
  }

  private static CatalogSkill skillOf(CatalogEntry entry) {
    return new CatalogSkill(entry.skillKey(), entry.name(), entry.description(), entry.tags());
  }

  /**
   * Las skills que rigen, como las lee el evaluador: la foto de la
   * calibración vigente (del desafío o del curso) y, sin foto, los adjuntos
   * del curso. Si no se pueden leer, ninguna.
   * @param courseCohortId curso del turno
   * @param challengeId desafío de la sesión, o null si es de curso
   * @return las directivas, en orden de ejecución
   */
  public List<EvaluatorSkillDirective> governing(UUID courseCohortId, UUID challengeId) {
    try {
      return directives.findGovernedDirectives(courseCohortId, challengeId)
          .orElseGet(() -> directives.findActiveDirectives(courseCohortId));
    } catch (RuntimeException failure) {
      LOG.warn("Skills vigentes del copiloto no disponibles: {}", failure.getClass().getSimpleName());
      return List.of();
    }
  }

  /**
   * Reglas de skills de un parche: las claves del catálogo y el control del
   * texto de una skill en línea.
   * @param teacherUserId docente delegado del turno; null deja sin validar las
   * claves
   * @return las reglas; si el catálogo no se puede leer, sin claves (no se
   * valida la clave, la valida la entrega)
   */
  public CopilotSkillRules rulesFor(UUID teacherUserId) {
    if (teacherUserId == null) {
      return CopilotSkillRules.textOnly(this::inlineRejection);
    }
    try {
      Set<String> keys = Set.copyOf(visibleTo(teacherUserId).stream().map(CatalogSkill::key).toList());
      return new CopilotSkillRules(keys, this::inlineRejection);
    } catch (RuntimeException failure) {
      return CopilotSkillRules.textOnly(this::inlineRejection);
    }
  }

  /**
   * Lo mismo que rechaza el alta de una skill en línea: el sanitizador de
   * Markdown y el tope de largo por skill.
   * @param name nombre de la skill
   * @param markdown contenido
   * @return el motivo corto, sin el contenido, o vacío si se acepta
   */
  Optional<String> inlineRejection(String name, String markdown) {
    try {
      skillLimits.requireSkillFits(name, markdown);
      sanitizer.sanitize(markdown);
      return Optional.empty();
    } catch (SkillContentRejected rejected) {
      return Optional.of("El contenido no cumple las reglas de seguridad de las skills (" + rejected.ruleCode() + ")");
    } catch (SkillContextLimitException exceeded) {
      return Optional.of("La skill supera el tope de " + skillLimits.maxCharsPerSkill() + " caracteres");
    }
  }
}
