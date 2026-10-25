package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Modelo recomendado para cada función, para destacarlo en los selectores
 * de Modelos LLM. Es una sugerencia: no restringe qué se puede registrar ni
 * asignar a un curso; sí restringe qué modelo puede activar un docente con su
 * key personal ({@link #admits}). Se reconoce por id, sin importar el
 * proveedor que lo publique. */
public final class RecommendedModels {
  /** Funciones que recomiendan cada modelo, en el orden de
   * {@link ModelFunction}. La moderación social recomienda dos: el safeguard
   * como principal (decide) y omni-moderation como respaldo. */
  private static final Map<String, List<ModelFunction>> FUNCTIONS_BY_MODEL =
      Map.of(
          "openai/gpt-oss-120b", List.of(ModelFunction.TUTOR, ModelFunction.GENERATOR),
          "qwen/qwen3.8-27b", List.of(ModelFunction.EVALUATOR),
          "openai/gpt-oss-20b", List.of(ModelFunction.MODERATOR),
          "openai/gpt-oss-safeguard-20b", List.of(ModelFunction.SOCIAL_MODERATION),
          "omni-moderation-latest", List.of(ModelFunction.SOCIAL_MODERATION));

  private RecommendedModels() { }

  /** Regla de la key personal (S2): solo los modelos recomendados para la
   * función; si el backend no recomienda ninguno, cualquier modelo.
   * @param modelId id tal como lo publica el proveedor
   * @param function función para la que se lo quiere usar
   * @return si el modelo se puede usar con una key personal en esa función */
  public static boolean admits(String modelId, ModelFunction function) {
    return !hasRecommendation(function) || recommendedFor(function).contains(normalize(modelId));
  }

  /** @param function función
   * @return ids de los modelos recomendados para ella, en minúscula; vacía si
   *     no recomienda ninguno */
  public static List<String> recommendedFor(ModelFunction function) {
    return FUNCTIONS_BY_MODEL.entrySet().stream().filter(entry -> entry.getValue().contains(function))
        .map(Map.Entry::getKey).sorted().toList();
  }

  private static boolean hasRecommendation(ModelFunction function) {
    return !recommendedFor(function).isEmpty();
  }

  private static String normalize(String modelId) {
    return modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
  }

  /** @param modelId id tal como lo publica el proveedor
   * @return funciones para las que el modelo es el recomendado, en minúsculas
   *     como en las rutas de asignación; vacía si no lo es para ninguna */
  public static List<String> functionsFor(String modelId) {
    return FUNCTIONS_BY_MODEL.getOrDefault(normalize(modelId), List.of()).stream()
        .map(function -> function.name().toLowerCase(Locale.ROOT))
        .toList();
  }
}
