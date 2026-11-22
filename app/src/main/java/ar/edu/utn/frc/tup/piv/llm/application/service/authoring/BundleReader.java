package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.TranscriptSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Lee un bundle en JSON campo por campo y junta los errores con su ruta, en
 * vez de cortar en el primero: la persona corrige todo de una vez. */
final class BundleReader {
  /** Falta un campo obligatorio. */
  static final String REQUIRED = "REQUIRED";
  /** El campo tiene otro tipo. */
  static final String INVALID_TYPE = "INVALID_TYPE";
  /** Texto más largo que el máximo. */
  static final String TOO_LONG = "TOO_LONG";
  /** Número fuera de rango o cantidad de elementos fuera de lo admitido. */
  static final String OUT_OF_RANGE = "OUT_OF_RANGE";
  /** Campo que el esquema no admite. */
  static final String UNKNOWN_FIELD = "UNKNOWN_FIELD";
  /** Valor que no es uno de los admitidos. */
  static final String INVALID_VALUE = "INVALID_VALUE";
  /** Nota máxima. */
  private static final int MAX_SCORE = 100;

  /** Errores juntados hasta ahora. */
  private final List<BundleViolation> found;

  /** Lector sin errores todavía. */
  BundleReader() {
    this.found = new ArrayList<>();
  }

  /** @param path ruta del campo
   * @param code código del error
   * @param message detalle sin contenido del bundle */
  void add(String path, String code, String message) {
    found.add(new BundleViolation(path, code, message));
  }

  /** @param issue error estructurado */
  void add(BundleViolation issue) {
    found.add(issue);
  }

  /** @return si todavía no hay errores */
  boolean clean() {
    return found.isEmpty();
  }

  /** @return los errores juntados */
  List<BundleViolation> violations() {
    return List.copyOf(found);
  }

  /** @param node objeto a revisar
   * @param path ruta del objeto
   * @param allowed campos admitidos
   * @return el objeto, o {@code null} si falta o no es objeto */
  JsonNode object(JsonNode node, String path, Set<String> allowed) {
    if (node == null || node.isNull()) {
      add(path, REQUIRED, "Falta el objeto");
      return null;
    }
    if (!node.isObject()) {
      add(path, INVALID_TYPE, "Tiene que ser un objeto");
      return null;
    }
    node.fieldNames().forEachRemaining(name -> {
      if (!allowed.contains(name)) {
        add(path + "." + name, UNKNOWN_FIELD, "Campo no admitido");
      }
    });
    return node;
  }

  /** @param node arreglo a revisar
   * @param path ruta del arreglo
   * @param min elementos mínimos
   * @param max elementos máximos
   * @return el arreglo, o {@code null} si no cumple */
  JsonNode array(JsonNode node, String path, int min, int max) {
    if (node == null || node.isNull()) {
      add(path, REQUIRED, "Falta la lista");
      return null;
    }
    if (!node.isArray()) {
      add(path, INVALID_TYPE, "Tiene que ser una lista");
      return null;
    }
    if (node.size() < min || node.size() > max) {
      add(path, OUT_OF_RANGE, "Tiene que tener entre " + min + " y " + max + " elementos");
      return null;
    }
    return node;
  }

  /** @param node valor a leer
   * @param path ruta del valor
   * @param max largo máximo
   * @return el texto, o {@code null} si falta o no cumple */
  String requiredText(JsonNode node, String path, int max) {
    if (node == null || node.isNull() || node.isTextual() && node.asText().isBlank()) {
      add(path, REQUIRED, "Falta el texto");
      return null;
    }
    return optionalText(node, path, max);
  }

  /** @param node valor a leer, puede faltar
   * @param path ruta del valor
   * @param max largo máximo
   * @return el texto, o {@code null} si falta o no cumple */
  String optionalText(JsonNode node, String path, int max) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isTextual()) {
      add(path, INVALID_TYPE, "Tiene que ser texto");
      return null;
    }
    if (node.asText().length() > max) {
      add(path, TOO_LONG, "Tiene que tener como máximo " + max + " caracteres");
      return null;
    }
    return node.asText();
  }

  /** @param node valor a leer
   * @param path ruta del valor
   * @return nota entera de 0 a 100, o {@code -1} si no cumple */
  int score(JsonNode node, String path) {
    if (node == null || node.isNull()) {
      add(path, REQUIRED, "Falta la nota");
      return -1;
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt()) {
      add(path, INVALID_TYPE, "Tiene que ser un número entero");
      return -1;
    }
    if (node.intValue() < 0 || node.intValue() > MAX_SCORE) {
      add(path, OUT_OF_RANGE, "Tiene que estar entre 0 y 100");
      return -1;
    }
    return node.intValue();
  }

  /** @param text texto que escribió una persona o una IA
   * @return el texto sin datos personales reconocibles ni etiquetas nuestras */
  static String clean(String text) {
    return text == null ? null : UntrustedText.neutralize(TranscriptSanitizer.anonymize(text));
  }
}
