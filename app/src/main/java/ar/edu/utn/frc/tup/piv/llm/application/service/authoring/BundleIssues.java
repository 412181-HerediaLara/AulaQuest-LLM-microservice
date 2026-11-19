package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Junta los errores y avisos de un bundle v2 con su ruta en JSON pointer (RFC
 * 6901), para que el docente los pegue a su agente de IA y los corrija todos de
 * una vez. */
final class BundleIssues {
  /** Nota máxima de una dimensión o un caso. */
  private static final int MAX_SCORE = 100;
  /** Errores juntados. */
  private final List<BundleViolation> errors;
  /** Avisos juntados. */
  private final List<BundleViolation> warnings;

  BundleIssues() {
    this.errors = new ArrayList<>();
    this.warnings = new ArrayList<>();
  }

  /** @param path ruta JSON pointer del campo
   * @param code código estable del error
   * @param message texto en español, sin contenido sensible del bundle */
  void error(String path, String code, String message) {
    errors.add(new BundleViolation(path, code, message));
  }

  /** @param path ruta JSON pointer del campo
   * @param code código estable del aviso
   * @param message texto en español que explica qué pasó con el campo */
  void warn(String path, String code, String message) {
    warnings.add(new BundleViolation(path, code, message));
  }

  /** @param violation error o aviso de cobertura
   * @param warning si corresponde a un aviso */
  void coverage(BundleViolation violation, boolean warning) {
    (warning ? warnings : errors).add(violation);
  }

  /** @return cuántos errores hay hasta ahora; sirve para saber si una sección
   * falló */
  int errorCount() {
    return errors.size();
  }

  /** @param bundle bundle armado, o {@code null} si hubo errores
   * @return el resultado con los errores y avisos juntados */
  BundleValidation result(RubricBundleV2 bundle) {
    return new BundleValidation(errors, warnings, null, bundle);
  }

  /** @param parent ruta del objeto padre, vacía para la raíz
   * @param token clave o índice del hijo
   * @return la ruta del hijo, con {@code ~} y {@code /} escapados */
  static String pointer(String parent, String token) {
    return parent + "/" + token.replace("~", "~0").replace("/", "~1");
  }

  /** @param path ruta del objeto
   * @param node valor a revisar
   * @param allowed campos que el esquema admite
   * @return el objeto, o {@code null} si falta o no es objeto; los campos
   *     ajenos generan avisos */
  JsonNode object(String path, JsonNode node, Set<String> allowed) {
    if (node == null || node.isNull()) {
      error(path, BundleReader.REQUIRED, "Falta el objeto");
      return null;
    }
    if (!node.isObject()) {
      error(path, BundleReader.INVALID_TYPE, "Tiene que ser un objeto");
      return null;
    }
    node.fieldNames().forEachRemaining(name -> {
      if (!allowed.contains(name)) {
        warn(pointer(path, name), BundleReader.UNKNOWN_FIELD,
            "El campo '" + name + "' no se usa en el bundle v2 y se ignora");
      }
    });
    return node;
  }

  /** @param path ruta de la lista
   * @param node valor a revisar
   * @param min elementos mínimos
   * @param max elementos máximos
   * @param noun qué cuentan los elementos, para el mensaje
   * @return la lista, o {@code null} si falta o no cumple */
  JsonNode array(String path, JsonNode node, int min, int max, String noun) {
    if (node == null || node.isNull()) {
      error(path, BundleReader.REQUIRED, "Falta la lista de " + noun);
      return null;
    }
    if (!node.isArray()) {
      error(path, BundleReader.INVALID_TYPE, "Tiene que ser una lista");
      return null;
    }
    if (node.size() < min || node.size() > max) {
      error(path, BundleReader.OUT_OF_RANGE, "Tiene que tener entre " + min + " y " + max + " " + noun);
      return null;
    }
    return node;
  }

  /** @param node valor obligatorio
   * @param path ruta del valor
   * @param max largo máximo en caracteres
   * @return el texto, o {@code null} si falta, está vacío o es demasiado largo
   */
  String requiredText(JsonNode node, String path, int max) {
    if (node == null || node.isNull() || node.isTextual() && node.asText().isBlank()) {
      error(path, BundleReader.REQUIRED, "Falta el texto");
      return null;
    }
    return optionalText(node, path, max);
  }

  /** @param node valor opcional
   * @param path ruta del valor
   * @param max largo máximo en caracteres
   * @return el texto, o {@code null} si no vino o no cumple */
  String optionalText(JsonNode node, String path, int max) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isTextual()) {
      error(path, BundleReader.INVALID_TYPE, "Tiene que ser texto");
      return null;
    }
    if (node.asText().length() > max) {
      error(path, BundleReader.TOO_LONG, "Tiene que tener como máximo " + max + " caracteres");
      return null;
    }
    return node.asText();
  }

  /** @param node nota a revisar
   * @param path ruta de la nota
   * @param label cómo nombrar la nota en el mensaje, p. ej. "La nota de
   *     'claridad' del caso 3"
   * @return la nota entera de 0 a 100, o {@code -1} si no cumple */
  int score(JsonNode node, String path, String label) {
    if (node == null || node.isNull()) {
      error(path, BundleReader.REQUIRED, label + " es obligatoria");
      return -1;
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt()) {
      error(path, BundleReader.INVALID_TYPE, label + " tiene que ser un número entero entre 0 y " + MAX_SCORE);
      return -1;
    }
    int value = node.intValue();
    if (value < 0 || value > MAX_SCORE) {
      error(path, BundleReader.OUT_OF_RANGE,
          label + " tiene que ser un número entre 0 y " + MAX_SCORE + "; llegó " + value);
      return -1;
    }
    return value;
  }
}
