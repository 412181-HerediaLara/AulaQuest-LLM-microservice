package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;

/** Pasa a texto y de vuelta las keys salteadas que se guardan con la fila del
 * turno. */
final class SkippedKeysCodec {
  /** Serializa las keys salteadas de la fila del turno. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Forma de las keys salteadas guardadas. */
  private static final TypeReference<List<SkippedKey>> SKIPPED_TYPE = new TypeReference<>() { };

  private SkippedKeysCodec() {
  }

  /** @param skipped keys salteadas
   * @return su texto JSON */
  static String write(List<SkippedKey> skipped) {
    try {
      return JSON.writeValueAsString(skipped);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudieron serializar las keys salteadas", failure);
    }
  }

  /** @param json texto guardado, posiblemente vacío o ilegible
   * @return las keys salteadas, o vacío si no se pueden leer */
  static List<SkippedKey> read(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    try {
      return JSON.readValue(json, SKIPPED_TYPE);
    } catch (JsonProcessingException failure) {
      return List.of();
    }
  }
}
