package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Un error de validación de la salida, por ruta.
 * @param pointer JSON pointer del valor (vacío para la raíz)
 * @param message qué regla no cumple */
public record SchemaViolation(String pointer, String message) { }
