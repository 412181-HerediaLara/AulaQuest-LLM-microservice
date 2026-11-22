package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Persistencia del efecto de una calibración: la respuesta "sin paquete" por
 * hash de entrada, reutilizable entre corridas, y el efecto medido. */
public interface CalibrationEffectPort {
  /** Notas de un caso evaluado sin el paquete.
   * @param scores nota por dimensión
   * @param doubtful si el equipo declaró duda en el caso */
  record Baseline(Map<String, Integer> scores, boolean doubtful) {
    /** Copia defensiva de las notas. */
    public Baseline {
      scores = Map.copyOf(scores);
    }
  }

  /** @param runId corrida que consulta; fija la organización
   * @param hashes hashes de entrada de sus casos
   * @return las respuestas "sin" ya guardadas, por hash */
  Map<String, Baseline> findBaselines(UUID runId, Collection<String> hashes);

  /** Guarda la respuesta "sin" de un caso; si ya existe, la deja como está.
   * @param runId corrida que la obtuvo; fija la organización
   * @param hash hash de la entrada del caso
   * @param baseline notas obtenidas */
  void saveBaseline(UUID runId, String hash, Baseline baseline);

  /** Guarda en la corrida su efecto medido.
   * @param runId corrida de calibración
   * @param effect comparación con y sin paquete */
  void recordEffect(UUID runId, CalibrationEffect.Result effect);

  // El mismo efecto sin los casos de origen de las reglas nuevas.
  /** @param runId corrida medida
   * @param effect efecto sin los casos de los que nacieron las reglas nuevas */
  default void recordNewCasesEffect(UUID runId, CalibrationEffect.Result effect) {
    // Sin almacenamiento propio no hay efecto separado que guardar.
  }
}
