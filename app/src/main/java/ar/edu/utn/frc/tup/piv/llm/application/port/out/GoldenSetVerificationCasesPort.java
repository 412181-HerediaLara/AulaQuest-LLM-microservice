package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lo que hace falta del golden set en borrador y de la rúbrica para sumarle
 * los casos que el docente resolvió. */
public interface GoldenSetVerificationCasesPort {
  /** @param goldenSetVersionId versión de golden set
   * @return nota de referencia de cada caso, con el intento de origen si el
   *     caso entró como verificación; vacío si la versión no está en borrador
   *     (una versión publicada no se toca) */
  Optional<List<Existing>> existingIfDraft(UUID goldenSetVersionId);

  /** Casos de la versión en cualquier estado: la calibración los mide antes
   * de publicarlos.
   * @param goldenSetVersionId versión de golden set
   * @return nota de referencia de cada caso, en orden */
  List<Existing> cases(UUID goldenSetVersionId);

  /** @param rubricVersionId versión de rúbrica de la calibración
   * @return las dimensiones de la rúbrica con sus puntajes de ancla */
  List<RubricDimension> dimensions(UUID rubricVersionId);

  /** Agrega un caso de verificación al final del golden set en borrador.
   * @param goldenSetVersionId versión en borrador
   * @param transcript conversación saneada y acotada que vio el evaluador
   * @param scores nota aprobada por el docente, por clave de dimensión de la rúbrica
   * @param attemptId intento resuelto de origen */
  void append(UUID goldenSetVersionId, JsonNode transcript, Map<String, Integer> scores, UUID attemptId);

  /** @param scores nota de referencia del caso
   * @param attemptId intento de origen, o nulo si lo escribió el docente */
  record Existing(Map<String, Integer> scores, UUID attemptId) {
    /** Copia defensiva de la nota. */
    public Existing {
      scores = Map.copyOf(scores);
    }
  }

  /** @param key clave de la dimensión
   * @param anchors puntajes de ancla, ascendentes */
  record RubricDimension(String key, List<Integer> anchors) {
    /** Copia defensiva de las anclas. */
    public RubricDimension {
      anchors = List.copyOf(anchors);
    }
  }
}
