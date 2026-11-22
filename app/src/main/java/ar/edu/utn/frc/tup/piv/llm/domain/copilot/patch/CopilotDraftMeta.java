package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

// Metadatos del borrador fuera del bundle v2 (columna draft_meta): casos,
// ensayo, skills, resumen, rúbrica propia y ediciones. Es inmutable.
/**
 * @param caseStatus estado de cada caso, por índice de golden_cases
 * @param skillsDecision decisión sobre skills
 * @param summaryApproved si el docente aprobó el resumen
 * @param ownRubric si el desafío usa rúbrica propia
 * @param edits última edición por elemento
 * @param guide modo de acompañamiento e idioma; puede ser nulo
 */
public record CopilotDraftMeta(
    List<CaseStatus> caseStatus,
    SkillsDecision skillsDecision,
    boolean summaryApproved,
    boolean ownRubric,
    List<Edit> edits,
    Guide guide) {

  /** Compatibilidad: metadatos sin modo de acompañamiento elegido.
   * @param statusesParam estado de cada caso
   * @param skillsParam decisión sobre skills
   * @param approvedParam si el docente aprobó el resumen
   * @param ownParam si el desafío usa rúbrica propia
   * @param editsParam última edición por elemento */
  public CopilotDraftMeta(List<CaseStatus> statusesParam, SkillsDecision skillsParam, boolean approvedParam,
      boolean ownParam, List<Edit> editsParam) {
    this(statusesParam, skillsParam, approvedParam, ownParam, editsParam, null);
  }

  /** Sin modo de acompañamiento elegido, queda {@link Guide#UNSET}. */
  public CopilotDraftMeta {
    if (guide == null) {
      guide = Guide.UNSET;
    }
  }

  /** @param next modo de acompañamiento nuevo
   * @return copia con ese modo */
  public CopilotDraftMeta withGuide(Guide next) {
    return new CopilotDraftMeta(caseStatus, skillsDecision, summaryApproved, ownRubric, edits, next);
  }

  /**
   * @return copia de los estados de casos
   */
  @Override
  public List<CaseStatus> caseStatus() {
    return List.copyOf(caseStatus);
  }

  /**
   * @return la decisión, o pendiente si no se decidió
   */
  @Override
  public SkillsDecision skillsDecision() {
    return skillsDecision == null ? SkillsDecision.PENDING : skillsDecision;
  }

  /**
   * @return copia de las ediciones
   */
  @Override
  public List<Edit> edits() {
    return List.copyOf(edits);
  }

  /** @return borrador vacío: sin casos, skills pendientes, resumen sin aprobar */
  public static CopilotDraftMeta empty() {
    return new CopilotDraftMeta(List.of(), SkillsDecision.PENDING, false, false, List.of());
  }

  /** Cómo quiere el docente que lo acompañen: se elige al empezar la sesión. */
  public enum GuideMode {
    /** Primera vez: se explica todo con la versión ampliada. */
    FIRST_TIME,
    /** Al grano: un renglón por concepto; la ampliada solo si la pide. */
    DIRECT
  }

  /** Modo de acompañamiento e idioma de las explicaciones.
   * @param mode modo elegido, o nulo si todavía no eligió
   * @param lang idioma de las explicaciones (es, en o pt); nulo es español */
  public record Guide(GuideMode mode, String lang) {
    /** Idioma por defecto. */
    public static final String DEFAULT_LANG = "es";
    /** Todavía no se eligió el modo. */
    public static final Guide UNSET = new Guide(null, DEFAULT_LANG);

    /** @return el idioma normalizado: nulo o vacío es español */
    @Override
    public String lang() {
      return lang == null || lang.isBlank() ? DEFAULT_LANG : lang.strip().toLowerCase(java.util.Locale.ROOT);
    }

    /** @return si el docente ya eligió el modo */
    public boolean chosen() {
      return mode != null;
    }
  }

  /** Decisión sobre skills. */
  public enum SkillsDecision {
    /** Todavía no se decidió. */
    PENDING,
    /** Usar skills. */
    USE,
    /** Seguir sin skills. */
    SKIP,
    /** Desafío: rigen las skills del curso, con las versiones exactas. Es el
     * valor inicial de una sesión de desafío; elegir otras skills lo reemplaza. */
    INHERIT
  }

  /** Revisión de las notas de un caso. */
  public enum ReviewStatus {
    /** Las notas faltan confirmar o cambiaron desde la última confirmación. */
    TO_REVIEW,
    /** El docente confirmó las notas. */
    CONFIRMED
  }

  /** Estado del ensayo de un caso. */
  public enum RehearsalState {
    /** No se ensayó. */
    NONE,
    /** Se ensayó y el resultado vigente corresponde al borrador actual. */
    DONE,
    /** Se ensayó, pero cambió el criterio, las skills o el prompt después. */
    STALE,
    /** El docente lo salteó explícitamente. */
    SKIPPED
  }

  // Estado de un caso del borrador. index: posición en golden_cases, desde 0.
  // rehearsalScores: notas del ensayo, o null si no hubo. generation: intentos
  // y tolerancia, o null. teamRehearsal: detalle del ensayo con el equipo
  // (decisión 15), o null.
  public record CaseStatus(int index, ReviewStatus status, RehearsalState rehearsal,
      Map<String, Integer> rehearsalScores, ProposedGoldenCase.Generation generation, JsonNode teamRehearsal) {

    /** Copia el detalle para que el estado sea inmutable. */
    public CaseStatus {
      if (teamRehearsal != null) {
        teamRehearsal = teamRehearsal.deepCopy();
      }
    }

    /** Compatibilidad con estados sin detalle del equipo. */
    public CaseStatus(int indexParam, ReviewStatus statusParam, RehearsalState rehearsalParam,
        Map<String, Integer> scoresParam, ProposedGoldenCase.Generation generationParam) {
      this(indexParam, statusParam, rehearsalParam, scoresParam, generationParam, null);
    }

    /** @return copia defensiva del resultado del equipo */
    @Override
    public JsonNode teamRehearsal() {
      return teamRehearsal == null ? null : teamRehearsal.deepCopy();
    }

    /**
     * Estado sin dato de generación (caso cargado a mano o generado sin ensayo).
     * @param indexParam posición del caso
     * @param statusParam revisión de las notas
     * @param rehearsalParam estado del ensayo
     * @param scoresParam notas del ensayo, o null
     */
    public CaseStatus(int indexParam, ReviewStatus statusParam, RehearsalState rehearsalParam,
        Map<String, Integer> scoresParam) {
      this(indexParam, statusParam, rehearsalParam, scoresParam, null);
    }

    /**
     * @return copia de los puntajes del ensayo, o null si no hubo ensayo
     */
    @Override
    public Map<String, Integer> rehearsalScores() {
      return rehearsalScores == null ? null : Map.copyOf(rehearsalScores);
    }

    /**
     * @param index posición del caso
     * @return estado inicial: por revisar, sin ensayo
     */
    public static CaseStatus initial(int index) {
      return new CaseStatus(index, ReviewStatus.TO_REVIEW, RehearsalState.NONE, null);
    }
  }

  /**
   * Última edición de un elemento.
   * @param path elemento editado, por ejemplo {@code
   * dimensions[claridad].description}
   * @param by autor de la edición
   * @param turnNo turno en que se hizo
   */
  public record Edit(String path, CopilotPatchAuthor by, int turnNo) { }
}
