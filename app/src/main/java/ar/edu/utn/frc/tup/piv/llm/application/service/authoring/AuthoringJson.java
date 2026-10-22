package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Lectura y escritura JSON del asistente, con errores sin el contenido. */
final class AuthoringJson {
  /** Serializador JSON. */
  private final ObjectMapper mapper;

  /** @param mapperParam serializador JSON */
  AuthoringJson(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param text respuesta cruda del modelo
   * @return el objeto JSON que contiene
   * @throws InvalidAuthoringOutputException si no hay un objeto JSON */
  JsonNode modelObject(String text) {
    try {
      JsonNode node = mapper.readTree(JsonObjectExtractor.extract(text == null ? "" : text));
      if (node == null || !node.isObject()) {
        throw new InvalidAuthoringOutputException("the model output is not a JSON object");
      }
      return node;
    } catch (JsonProcessingException e) {
      throw new InvalidAuthoringOutputException("the model output is not valid JSON", e);
    }
  }

  /** @param json entrada guardada
   * @param type tipo de la entrada
   * @param <T> tipo de la entrada
   * @return la entrada leída */
  <T> T read(String json, Class<T> type) {
    try {
      return mapper.readValue(json, type);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("La entrada guardada es ilegible", e);
    }
  }

  /** @param value valor a guardar
   * @return el valor en JSON */
  String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El resultado no se pudo serializar", e);
    }
  }

  /** @param node objeto JSON
   * @param field campo de texto
   * @return el texto, o {@code null} si falta o no es texto */
  static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isTextual() ? value.asText() : null;
  }
}
