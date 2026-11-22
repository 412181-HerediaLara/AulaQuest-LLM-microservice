package ar.edu.utn.frc.tup.piv.llm.harness;

import java.util.List;
import java.util.Map;

/**
 * Guion de un recorrido de K7: el curso (o desafío) sintético, su material, la rúbrica que el docente tiene en
 * mente y los mensajes fijos por etapa. Todo es inventado: no hay datos reales.
 *
 * @param id identificador del recorrido
 * @param label nombre legible
 * @param challenge si el recorrido calibra un desafío que hereda la rúbrica del curso de otro recorrido
 * @param sourceJourney recorrido cuyo curso es el del desafío; nulo en los de curso
 * @param courseName nombre inventado del curso
 * @param material fragmentos del material del curso (uno por fila de {@code rag_chunks})
 * @param statement enunciado del desafío; nulo en un curso
 * @param dimensions rúbrica que el docente tiene en mente (vacía en un desafío que hereda)
 * @param messages mensajes del docente por etapa, en el orden en que los manda hasta que la etapa se completa
 * @param useCatalogSkill si el docente pide una skill del catálogo sembrado (si no hay, ninguna)
 * @param targets objetivos de los casos pedidos: un entero por dimensión, en el orden de la rúbrica
 * @param quirk mala conducta del copiloto FALSO para este recorrido; el modelo real la ignora
 */
record K7Script(String id, String label, boolean challenge, String sourceJourney, String courseName,
    List<String> material, String statement, List<Dim> dimensions, Map<String, List<String>> messages,
    boolean useCatalogSkill, List<List<Integer>> targets, Quirk quirk) {

  /** Etapas con mensajes, en el orden del recorrido. */
  static final List<String> STAGES = List.of("SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES", "REHEARSAL", "SUMMARY");

  /** Cómo se porta el copiloto falso, para ejercitar los caminos de falla sin gastar cuota. */
  enum Quirk {
    /** Responde bien. */
    NONE,
    /** No propone el parche de FOCUS: el docente usa la edición manual. */
    NO_PATCH_FOCUS,
    /** Responde basura en el primer intento de cada turno: el servidor reintenta con el error. */
    INVALID_ONCE,
    /** No pide los casos: el docente los pide con el botón. */
    NO_REQUEST_CASES
  }

  /**
   * Un nivel de una dimensión.
   *
   * @param behavior conducta que se ve en la conversación
   * @param example ejemplo corto
   */
  record Level(String behavior, String example) { }

  /**
   * Una dimensión de la rúbrica del docente.
   *
   * @param key clave
   * @param name nombre
   * @param weight peso
   * @param description criterio
   * @param low nivel bajo
   * @param medium nivel medio
   * @param high nivel alto
   */
  record Dim(String key, String name, int weight, String description, Level low, Level medium, Level high) { }

  /** @return cuántos mensajes manda como máximo en una corrida sin ediciones manuales */
  int maxMessages() {
    return messages.values().stream().mapToInt(List::size).sum();
  }

  /**
   * @param stage etapa
   * @return mensajes de la etapa; vacío si no tiene
   */
  List<String> messagesOf(String stage) {
    return messages.getOrDefault(stage, List.of());
  }
}
