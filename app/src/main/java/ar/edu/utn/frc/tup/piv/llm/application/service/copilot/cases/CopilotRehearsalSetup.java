package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseTeamScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService.PreviewSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Arma lo que el ensayo del equipo ve además de la rúbrica: las skills que
 * evaluaría la entrega y las reglas vigentes del docente. Las resuelve como
 * la entrega (catálogo: última versión AVAILABLE; en línea: markdown
 * sanitizado; INHERIT: las que rigen; SKIP: ninguna) pero sin guardar nada.
 */
public class CopilotRehearsalSetup {
  /** Campo del bundle con las skills. */
  private static final String SKILLS = "skills";

  /** Skills que rigen al curso o al desafío. */
  private final CopilotSkillCatalog catalog;
  /** Versiones de skills del catálogo. */
  private final SkillVersionPort versions;
  /** Sanitizador del alta de una skill. */
  private final SkillMarkdownSanitizer sanitizer;
  /** Reglas del docente. */
  private final CourseEvaluatorRulesPort rules;

  /** El ensayo no puede armar el paquete: una skill del borrador no existe o
   * no pasa la sanitización. */
  public static final class SetupException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** @param message motivo, sin el contenido de la skill */
    SetupException(String message) {
      super(message);
    }

    /** @param message motivo, sin el contenido de la skill
     * @param cause regla de seguridad que la rechazó */
    SetupException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /**
   * @param catalogParam skills que rigen
   * @param versionsParam versiones del catálogo
   * @param sanitizerParam sanitizador del alta de skills
   * @param rulesParam reglas del docente
   */
  public CopilotRehearsalSetup(CopilotSkillCatalog catalogParam, SkillVersionPort versionsParam,
      SkillMarkdownSanitizer sanitizerParam, CourseEvaluatorRulesPort rulesParam) {
    this.catalog = catalogParam;
    this.versions = versionsParam;
    this.sanitizer = sanitizerParam;
    this.rules = rulesParam;
  }

  /**
   * @param session sesión cuyo borrador se ensaya
   * @return skills y reglas del ensayo
   * @throws SetupException si una skill del borrador no se puede resolver
   */
  public ProposedCaseTeamScorer.Package of(CopilotSession session) {
    return new ProposedCaseTeamScorer.Package(session.challengeId(), skillsOf(session),
        rules.currentRulesFor(session.courseCohortId()));
  }

  private List<PreviewSkill> skillsOf(CopilotSession session) {
    SkillsDecision decision = CopilotDraftJson.metaOf(session.draftMeta()).skillsDecision();
    boolean challenge = session.challengeId() != null;
    if (decision == SkillsDecision.SKIP || decision == SkillsDecision.INHERIT && !challenge) {
      return List.of();
    }
    if (decision == SkillsDecision.INHERIT) {
      return catalog.governing(session.courseCohortId(), session.challengeId()).stream()
          .map(directive -> new PreviewSkill(null, directive.skillKey(), 0, directive.name(),
              directive.systemInstruction()))
          .toList();
    }
    List<PreviewSkill> skills = new ArrayList<>();
    JsonNode listed = session.bundleDraft().path(SKILLS);
    for (JsonNode item : listed.isArray() ? listed : List.<JsonNode>of()) {
      skills.add(item.hasNonNull("key") ? catalogSkill(item.get("key").asText()) : inlineSkill(item));
    }
    return List.copyOf(skills);
  }

  private PreviewSkill catalogSkill(String key) {
    var latest = versions.findVersions(key).stream().filter(v -> v.state() == SkillState.AVAILABLE)
        .max(Comparator.comparingInt(v -> v.versionNumber()))
        .orElseThrow(() -> new SetupException("La skill de catálogo no tiene una versión publicada"));
    String name = versions.findVersionWithMetadata(latest.skillVersionId())
        .map(SkillVersionPort.SkillVersionWithMetadata::name).orElse(null);
    return new PreviewSkill(latest.skillVersionId(), key, latest.versionNumber(), name == null ? key : name,
        latest.contentMarkdown());
  }

  private PreviewSkill inlineSkill(JsonNode item) {
    String name = item.path("name").asText("");
    try {
      return new PreviewSkill(null, name, 0, name, sanitizer.sanitize(item.path("markdown").asText("")).markdown());
    } catch (SkillContentRejected rejected) {
      throw new SetupException("El contenido de una skill no cumple las reglas de seguridad", rejected);
    }
  }
}
