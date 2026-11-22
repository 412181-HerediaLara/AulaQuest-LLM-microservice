package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.Map;

/** Error o aviso de un bundle, con ruta y parámetros opcionales.
 * @param path ruta del campo
 * @param code código estable
 * @param message detalle para la persona
 * @param params parámetros estructurados, o null */
public record BundleViolation(String path, String code, String message, Map<String, Object> params) {
  /** @param pathParam ruta del campo
   * @param codeParam código estable
   * @param messageParam detalle para la persona */
  public BundleViolation(String pathParam, String codeParam, String messageParam) {
    this(pathParam, codeParam, messageParam, null);
  }
}
