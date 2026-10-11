package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** Resultado del chequeo de coherencia entre la política, la práctica y el
 * examen (MOD-H12). Nombra reglas, casos y categorías; nunca el texto de un
 * mensaje.
 * @param blocking hallazgos que impiden activar la política
 * @param warnings hallazgos que se informan pero no impiden activar */
public record CorpusCoherence(List<Finding> blocking, List<Finding> warnings) {

  /** Compacto: copias inmutables. */
  public CorpusCoherence {
    blocking = List.copyOf(blocking);
    warnings = List.copyOf(warnings);
  }

  /** @param rule código corto de la regla (por ejemplo golden_label_mismatch)
   * @param subject categoría o referencia del caso afectado
   * @param detail explicación sin texto de mensajes */
  public record Finding(String rule, String subject, String detail) {
  }

  /** @return true si no hay hallazgos que bloqueen */
  public boolean canActivate() {
    return blocking.isEmpty();
  }
}
