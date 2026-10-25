package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Payload de {@code PARAMETER_CATALOG_DECLARED} en {@code snake_case}.
 * @param catalogVersion entero creciente; la lista es un snapshot completo
 * @param parameters parámetros que Tema 07 declara */
public record ParameterCatalogDeclaredPayload(
    @JsonProperty("catalog_version") int catalogVersion,
    List<Parameter> parameters) {

  /** @param key clave con prefijo {@code t07.}
   * @param parameterType SYSTEM o COURSE
   * @param valueType tipo del valor
   * @param defaultValue el que usa el código
   * @param bounds mínimo y máximo, nulos si no hay
   * @param readiness READY o PLANNED */
  public record Parameter(
      String key,
      @JsonProperty("parameter_type") String parameterType,
      @JsonProperty("value_type") String valueType,
      @JsonProperty("default_value") Object defaultValue,
      @JsonUnwrapped Bounds bounds,
      String readiness) {

    static Parameter from(DeclaredParameter item) {
      return new Parameter(item.key(), item.type().name(),
          item.valueType().name(), item.defaultValue(),
          new Bounds(item.range().min(), item.range().max()),
          item.readiness().name());
    }
  }

  /** @param min límite inferior, o nulo
   * @param max límite superior, o nulo */
  public record Bounds(
      @JsonProperty("min_value") Long min,
      @JsonProperty("max_value") Long max) { }

  /** @param catalogVersion versión del catálogo
   * @param declared parámetros declarados
   * @return el payload de cable */
  public static ParameterCatalogDeclaredPayload of(int catalogVersion,
      List<DeclaredParameter> declared) {
    return new ParameterCatalogDeclaredPayload(catalogVersion,
        declared.stream().map(Parameter::from).toList());
  }
}
