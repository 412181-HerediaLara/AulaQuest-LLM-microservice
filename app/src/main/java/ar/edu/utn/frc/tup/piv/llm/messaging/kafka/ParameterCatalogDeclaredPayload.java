package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Payload de {@code PARAMETER_CATALOG_DECLARED}, como lo define Backoffice.
 * @param ownerMicroservice dueño del catálogo, igual a la clave Kafka
 * @param catalogVersion entero creciente; la lista es un snapshot completo
 * @param parameters parámetros que Tema 07 declara */
public record ParameterCatalogDeclaredPayload(
    @JsonProperty("owner_microservice") String ownerMicroservice,
    @JsonProperty("catalog_version") int catalogVersion,
    List<Parameter> parameters) {

  /** @param paramKey clave con prefijo {@code t07.}
   * @param texts nombre y descripción en español
   * @param kind quién lo fija y de qué tipo es
   * @param defaultValue el que usa el código
   * @param validationRules límites declarativos, sin las claves nulas
   * @param readiness READY o PLANNED */
  public record Parameter(
      @JsonProperty("param_key") String paramKey,
      @JsonUnwrapped Texts texts,
      @JsonUnwrapped Kind kind,
      @JsonProperty("default_value") Object defaultValue,
      @JsonProperty("validation_rules") Rules validationRules,
      String readiness) {

    static Parameter from(DeclaredParameter item) {
      return new Parameter(item.key(),
          new Texts(item.label().name(), item.label().description()),
          new Kind(item.type().name(), item.valueType().name()),
          item.defaultValue(),
          new Rules(item.range().min(), item.range().max()),
          item.readiness().name());
    }
  }

  /** @param name nombre legible, en español
   * @param description qué controla, en español */
  public record Texts(String name, String description) { }

  /** @param parameterType SYSTEM o COURSE
   * @param valueType tipo del valor */
  public record Kind(
      @JsonProperty("parameter_type") String parameterType,
      @JsonProperty("value_type") String valueType) { }

  /** @param min límite inferior, o ausente
   * @param max límite superior, o ausente */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Rules(Long min, Long max) { }

  /** @param owner dueño del catálogo
   * @param catalogVersion versión del catálogo
   * @param declared parámetros declarados
   * @return el payload de cable */
  public static ParameterCatalogDeclaredPayload of(String owner,
      int catalogVersion, List<DeclaredParameter> declared) {
    return new ParameterCatalogDeclaredPayload(owner, catalogVersion,
        declared.stream().map(Parameter::from).toList());
  }
}
