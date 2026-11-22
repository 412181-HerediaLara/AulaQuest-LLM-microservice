package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import java.util.List;
import java.util.Map;

/**
 * Checklist de una etapa, calculado por el código (diseño K1 §5).
 * El front tilda según este resultado, no según el modelo.
 *
 * @param stage etapa a la que pertenece
 * @param items requisitos de la etapa, en orden fijo
 * @param complete {@code true} si todos los requisitos se cumplen
 */
public record StageChecklist(CopilotStage stage, List<Item> items, boolean complete) {

  /** Copia defensiva de los requisitos. */
  public StageChecklist {
    items = List.copyOf(items);
  }

  /**
   * @param stage etapa
   * @param items requisitos ya evaluados
   * @return checklist con {@code complete} según los requisitos
   */
  public static StageChecklist of(CopilotStage stage, List<Item> items) {
    return new StageChecklist(stage, items, items.stream().allMatch(Item::done));
  }

  /**
   * Códigos cerrados del checklist (contrato v1). El front los traduce;
   * el backend nunca manda texto.
   */
  public enum Code {
    /** Tipo de alcance válido y, si es desafío, con su id. */
    SCOPE_SET,
    /** Entre uno y cinco dimensiones completas. Detalle: count. */
    DIMENSIONS_COUNT,
    /** Cada peso es mayor que cero; la plataforma normaliza. Detalle: sum. */
    WEIGHTS_SUM_100,
    /** Cada dimensión tiene criterio no vacío. */
    CRITERIA_ALL,
    /**
     * Cada dimensión tiene sus tres niveles (bajo, medio y alto), cada uno con
     * conducta y ejemplo no vacíos.
     */
    LEVELS_ALL,
    /** Decidió usar skills o no; con uso, al menos una skill. */
    SKILLS_DECIDED,
    /** Casos del checklist: seis o más, con cobertura. Detalle: count. */
    CASES_COUNT,
    /** Faltan casos por nivel y criterio. */
    LEVELS_MISSING,
    /** Cobertura incompleta en un set anterior. */
    LEVELS_INCOMPLETE,
    /** Casos confirmados y con nota para cada dimensión vigente. */
    CASE_NOTES_CONFIRMED,
    /** Cada caso ensayado o salteado, ninguno desactualizado. */
    REHEARSAL_DONE,
    /** Propuesta del copiloto que espera la aprobación del docente. */
    PROPOSAL_PENDING,
    /** Resumen aprobado y bundle v2 válido. */
    SUMMARY_APPROVED
  }

  /**
   * Requisito evaluado.
   *
   * @param code código cerrado del requisito
   * @param done {@code true} si se cumple
   * @param detail datos auxiliares; vacío si no hay
   */
  public record Item(Code code, boolean done, Map<String, Object> detail) {

    /** Copia defensiva del detalle. */
    public Item {
      detail = Map.copyOf(detail);
    }

    /**
     * @param code código del requisito
     * @param done si se cumple
     * @return requisito sin detalle
     */
    static Item of(Code code, boolean done) {
      return new Item(code, done, Map.of());
    }
  }
}
