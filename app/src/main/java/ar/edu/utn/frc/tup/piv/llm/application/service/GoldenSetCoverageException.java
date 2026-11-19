package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Un golden set con seis o más casos no cubre los niveles de algún criterio
 * (decisión 13). Se responde 422 con el código {@link #CODE} y un error por
 * criterio incompleto en {@link #errors()}. */
public final class GoldenSetCoverageException extends RuntimeException {
  /** Código estable del error, el de la cobertura del bundle. */
  public static final String CODE = "LEVELS_MISSING";
  /** Texto para la persona. */
  private static final String DETAIL = "El Golden Set no cubre los niveles de todos los criterios: "
      + "cada criterio necesita al menos dos casos bajos, dos medios y dos altos";
  /** Serialización de la excepción: los errores son datos del cable. */
  private static final long serialVersionUID = 1L;
  /** Errores con la forma del bundle: path, code, message y params. */
  private final transient List<Map<String, Object>> issues;

  /** @param violations un error por criterio incompleto */
  public GoldenSetCoverageException(List<BundleViolation> violations) {
    super(DETAIL);
    this.issues = violations.stream().map(GoldenSetCoverageException::toMap).toList();
  }

  /** @return los errores para el cable, uno por criterio incompleto */
  public List<Map<String, Object>> errors() {
    return issues;
  }

  private static Map<String, Object> toMap(BundleViolation violation) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("path", violation.path());
    out.put("code", violation.code());
    out.put("message", violation.message());
    out.put("params", violation.params() == null ? Map.of() : violation.params());
    return out;
  }
}
