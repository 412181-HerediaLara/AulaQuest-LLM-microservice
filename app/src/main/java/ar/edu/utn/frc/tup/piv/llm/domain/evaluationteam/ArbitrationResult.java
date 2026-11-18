package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Resultado del árbitro sobre un intento: una decisión por cada dimensión con
 * desacuerdo de nivel. Las dimensiones en que A y B coinciden no figuran.
 * @param decisions decisión por clave de dimensión con desacuerdo */
public record ArbitrationResult(Map<String, ArbiterDecision> decisions) {
  /** Copia defensiva e inmutable. */
  public ArbitrationResult {
    decisions = Collections.unmodifiableMap(new LinkedHashMap<>(decisions));
  }

  /** @return si A y B coincidieron de nivel en todas las dimensiones */
  public boolean agreed() {
    return decisions.isEmpty();
  }

  /** @return las dimensiones que quedaron en duda */
  public Set<String> doubtful() {
    Set<String> keys = new java.util.LinkedHashSet<>();
    decisions.forEach((key, decision) -> {
      if (decision instanceof ArbiterDecision.Doubt) {
        keys.add(key);
      }
    });
    return keys;
  }

  /** @return si alguna dimensión quedó en duda: la nota se retiene */
  public boolean hasDoubt() {
    return !doubtful().isEmpty();
  }
}
