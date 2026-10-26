package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.util.List;

/**
 * Datos de una evaluación que no viajan en la nota pero sirven al docente.
 *
 * @param flags marcas para revisión docente, por ejemplo KEYWORD_STUFFING
 * @param excludedKeys dimensiones no medibles, fuera de la nota
 * @param rulesVersion versión de las reglas; se publica como modelo
 */
public record RulesNotes(List<String> flags, List<String> excludedKeys, String rulesVersion) {

  /** Copia defensiva de las listas. */
  public RulesNotes {
    flags = List.copyOf(flags);
    excludedKeys = List.copyOf(excludedKeys);
  }
}
