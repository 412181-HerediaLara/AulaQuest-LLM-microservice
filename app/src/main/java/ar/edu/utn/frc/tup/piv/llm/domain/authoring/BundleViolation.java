package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Un error de un bundle, con la ruta exacta para corregirlo.
 * @param path ruta del campo, p. ej. {@code golden_cases[2].reference_scores}
 * @param code código estable del error
 * @param message detalle para la persona, sin contenido del bundle */
public record BundleViolation(String path, String code, String message) { }
