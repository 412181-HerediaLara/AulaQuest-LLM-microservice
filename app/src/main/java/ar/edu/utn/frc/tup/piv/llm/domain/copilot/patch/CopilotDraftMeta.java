package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import java.util.List;
import java.util.Map;

/** Metadatos del borrador que el copiloto guarda junto al bundle v2 parcial (columna {@code draft_meta}):
 * estado de cada caso, ensayo, decisión sobre skills, aprobación del resumen, rúbrica propia y quién editó qué.
 * Es inmutable: el aplicador devuelve una copia nueva.
 * @param caseStatus estado de cada caso, alineado por índice con {@code golden_cases}
 * @param skillsDecision decisión sobre skills
 * @param summaryApproved si el docente aprobó el resumen
 * @param ownRubric si el desafío usa rúbrica propia
 * @param edits última edición por elemento */
public record CopilotDraftMeta(
    List<CaseStatus> caseStatus,
    SkillsDecision skillsDecision,
    boolean summaryApproved,
    boolean ownRubric,
    List<Edit> edits) {

  /** Copia defensiva de las listas. */
  public CopilotDraftMeta {
    caseStatus = List.copyOf(caseStatus);
    skillsDecision = skillsDecision == null ? SkillsDecision.PENDING : skillsDecision;
    edits = List.copyOf(edits);
  }

  /** @return borrador vacío: sin casos, skills pendientes, resumen sin aprobar */
  public static CopilotDraftMeta empty() {
    return new CopilotDraftMeta(List.of(), SkillsDecision.PENDING, false, false, List.of());
  }

  /** Decisión sobre skills. */
  public enum SkillsDecision {
    /** Todavía no se decidió. */
    PENDING,
    /** Usar skills. */
    USE,
    /** Seguir sin skills. */
    SKIP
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

  /** Estado de un caso del borrador.
   * @param index posición del caso en {@code golden_cases}, desde 0
   * @param status revisión de las notas
   * @param rehearsal estado del ensayo
   * @param rehearsalScores notas del evaluador en el ensayo, o null si no hubo */
  public record CaseStatus(int index, ReviewStatus status, RehearsalState rehearsal,
      Map<String, Integer> rehearsalScores) {

    /** Copia defensiva de los puntajes del ensayo. */
    public CaseStatus {
      rehearsalScores = rehearsalScores == null ? null : Map.copyOf(rehearsalScores);
    }

    /** @param index posición del caso
     * @return estado inicial: por revisar, sin ensayo */
    public static CaseStatus initial(int index) {
      return new CaseStatus(index, ReviewStatus.TO_REVIEW, RehearsalState.NONE, null);
    }
  }

  /** Última edición de un elemento.
   * @param path elemento editado, por ejemplo {@code dimensions[claridad].description}
   * @param by autor de la edición
   * @param turnNo turno en que se hizo */
  public record Edit(String path, CopilotPatchAuthor by, int turnNo) { }
}
