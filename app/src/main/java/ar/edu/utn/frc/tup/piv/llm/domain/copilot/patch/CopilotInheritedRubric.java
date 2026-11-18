package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * La rúbrica que un desafío puede heredar del curso: las dimensiones de la
 * calibración activa del curso, con la forma del bundle v2, o nada si el curso
 * no tiene calibración activa. Es dato de entrada del aplicador del parche:
 * sin él, el aplicador no administra la herencia.
 *
 * @param dimensions dimensiones del curso; nulo si no hay nada que heredar
 */
public record CopilotInheritedRubric(ArrayNode dimensions) {

  /** @return la herencia sin calibración activa: no se puede heredar */
  public static CopilotInheritedRubric unavailable() {
    return new CopilotInheritedRubric(null);
  }

  /** @return si el curso tiene una rúbrica que heredar */
  public boolean available() {
    return dimensions != null;
  }

  /** @return copia de las dimensiones heredables, o un arreglo vacío */
  public JsonNode copyOfDimensions() {
    return dimensions == null ? new ArrayNode(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance)
        : dimensions.deepCopy();
  }
}
