package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Lee el ensayo del modelo de un caso: solo comparación, aparte de la referencia. */
final class BundleRehearsalReader {
  private BundleRehearsalReader() { }

  /** @param reader lector con los errores
   * @param node ensayo del caso, ausente o nulo si no lo trae
   * @param path ubicación del campo
   * @param keys claves de la rúbrica
   * @return mapa vacío si no hay ensayo; vacío el Optional si es inválido */
  static Optional<Map<String, Integer>> read(BundleReader reader, JsonNode node, String path, List<String> keys) {
    if (node == null || node.isNull()) {
      return Optional.of(Map.of());
    }
    return BundleCasesReader.scores(reader, node, path, keys);
  }
}
