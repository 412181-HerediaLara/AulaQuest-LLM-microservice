package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Operación del parche que el copiloto o el docente aplican al borrador. La
 * lista es cerrada: cualquier otra operación se rechaza al parsear
 * (diseno-copiloto-k1.md §6, contrato-copiloto-v1.md).
 */
public sealed interface CopilotPatchOp {

  /** @return nombre de la operación tal como viaja en el JSON ({@code "op"}) */
  String op();

  /**
   * Alcance del borrador: curso o desafío.
   * @param kind {@link BundleKind#COURSE} o {@link BundleKind#CHALLENGE}
   * @param challengeId desafío; obligatorio solo con CHALLENGE
   * @param ownRubric si el desafío usa rúbrica propia
   */
  record SetScope(BundleKind kind, UUID challengeId, boolean ownRubric) implements CopilotPatchOp {
    @Override
    public String op() {
      return "set_scope";
    }
  }

  /**
   * Alta o edición de una dimensión. Los campos nulos no cambian (en una
   * dimensión existente); una dimensión nueva exige nombre, peso y descripción.
   * @param key clave snake_case
   * @param name nombre visible, o null
   * @param weight peso 0..100, o null
   * @param description criterio de la dimensión, o null
   */
  record UpsertDimension(String key, String name, BigDecimal weight, String description) implements CopilotPatchOp {
    @Override
    public String op() {
      return "upsert_dimension";
    }
  }

  /**
   * Conducta y ejemplo de uno o más niveles; la nota la fija el código.
   * @param key clave de la dimensión
   * @param low nivel bajo, o null
   * @param medium nivel medio, o null
   * @param high nivel alto, o null
   */
  record SetLevels(String key, LevelText low, LevelText medium, LevelText high) implements CopilotPatchOp {
    @Override
    public String op() {
      return "set_levels";
    }

    /**
     * @param level nivel pedido
     * @return el texto del nivel, o null si el parche no lo trae
     */
    public LevelText of(CopilotLevel level) {
      return switch (level) {
        case LOW -> low;
        case MEDIUM -> medium;
        case HIGH -> high;
      };
    }
  }

  /**
   * Conducta y ejemplo de un nivel.
   * @param behavior conducta observable en ese nivel
   * @param example ejemplo corto de esa conducta
   */
  record LevelText(String behavior, String example) {
  }

  /**
   * Quita una dimensión del borrador.
   * @param key clave de la dimensión
   */
  record RemoveDimension(String key) implements CopilotPatchOp {
    @Override
    public String op() {
      return "remove_dimension";
    }
  }

  /**
   * Instrucciones del docente para el evaluador.
   * @param text texto de las instrucciones
   */
  record SetTeacherPrompt(String text) implements CopilotPatchOp {
    @Override
    public String op() {
      return "set_teacher_prompt";
    }
  }

  /**
   * Referencia a una skill del catálogo.
   * @param key clave de la skill en el catálogo
   */
  record SelectSkill(String key) implements CopilotPatchOp {
    @Override
    public String op() {
      return "select_skill";
    }
  }

  /**
   * Skill en línea escrita por el docente.
   * @param name nombre de la skill
   * @param markdown contenido en Markdown
   */
  record AttachSkillMarkdown(String name, String markdown) implements CopilotPatchOp {
    @Override
    public String op() {
      return "attach_skill_markdown";
    }
  }

  /**
   * Quita una skill del borrador, por clave (catálogo) o por nombre (en línea).
   * Exactamente uno de los dos viene informado.
   * @param key clave de la skill del catálogo, o null
   * @param name nombre de la skill en línea, o null
   */
  record RemoveSkill(String key, String name) implements CopilotPatchOp {
    @Override
    public String op() {
      return "remove_skill";
    }
  }

  /**
   * Pedido de generación de casos. No toca el borrador: la tarea de generación
   * lo encola.
   * @param cases de 1 a 12 casos, cada uno con su puntaje objetivo por dimensión
   */
  record RequestCases(List<CaseRequest> cases) implements CopilotPatchOp {
    @Override
    public String op() {
      return "request_cases";
    }
  }

  /**
   * Nota de referencia de un caso. Solo la pone el docente.
   * @param caseIndex índice del caso en golden_cases, desde 0 (fuera de rango
   * es CASE_NOT_FOUND)
   * @param key clave de la dimensión
   * @param score nota 0..100
   */
  record SetCaseNote(int caseIndex, String key, int score) implements CopilotPatchOp {
    @Override
    public String op() {
      return "set_case_note";
    }
  }

  /**
   * El docente confirma las notas de un caso.
   * @param caseIndex índice del caso en golden_cases, desde 0 (fuera de rango
   * es CASE_NOT_FOUND)
   */
  record ConfirmCaseNotes(int caseIndex) implements CopilotPatchOp {
    @Override
    public String op() {
      return "confirm_case_notes";
    }
  }

  /**
   * El docente saltea el ensayo de un caso.
   * @param caseIndex índice del caso en golden_cases, desde 0 (fuera de rango
   * es CASE_NOT_FOUND)
   */
  record SkipRehearsal(int caseIndex) implements CopilotPatchOp {
    @Override
    public String op() {
      return "skip_rehearsal";
    }
  }

  /** El docente aprueba el resumen final. */
  record ApproveSummary() implements CopilotPatchOp {
    @Override
    public String op() {
      return "approve_summary";
    }
  }

  /**
   * Decisión sobre usar skills.
   * @param decision {@code USE}, {@code SKIP} o {@code INHERIT} (solo desafío);
   * nunca {@code PENDING}
   */
  record SetSkillsDecision(CopilotDraftMeta.SkillsDecision decision) implements CopilotPatchOp {

    /**
     * @param useSkills true para usar skills, false para seguir sin ellas
     */
    public SetSkillsDecision(boolean useSkills) {
      this(useSkills ? CopilotDraftMeta.SkillsDecision.USE : CopilotDraftMeta.SkillsDecision.SKIP);
    }

    /** @return true si la decisión es usar skills elegidas */
    public boolean useSkills() {
      return decision == CopilotDraftMeta.SkillsDecision.USE;
    }

    @Override
    public String op() {
      return "set_skills_decision";
    }
  }

  /**
   * Modo de acompañamiento que eligió el docente al empezar la sesión.
   * @param mode primera vez o al grano
   * @param lang idioma de las explicaciones (es, en o pt); nulo es español
   */
  record SetGuideMode(CopilotDraftMeta.GuideMode mode, String lang) implements CopilotPatchOp {
    @Override
    public String op() {
      return "set_guide_mode";
    }
  }

  /**
   * Un caso pedido con su puntaje objetivo por dimensión.
   * @param targets clave de dimensión → puntaje objetivo 0..100
   */
  record CaseRequest(Map<String, Integer> targets) {
    /** Copia defensiva de los objetivos. */
    public CaseRequest {
      targets = Map.copyOf(targets);
    }
  }
}
