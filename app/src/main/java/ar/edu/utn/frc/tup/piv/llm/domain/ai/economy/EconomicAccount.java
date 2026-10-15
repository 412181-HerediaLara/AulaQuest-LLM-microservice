package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Identidad técnica de fondos, independiente de la política de pagadores.
 * @param kind tipo de cuenta
 * @param courseCohortId cohorte propietaria
 * @param studentId alumno, exclusivamente para cuentas STUDENT */
public record EconomicAccount(Kind kind, UUID courseCohortId, UUID studentId) {
  /** Clases de cuenta soportadas por el mecanismo. */
  public enum Kind { STUDENT, COURSE }

  /** Valida que una cuenta no pueda cambiar de alcance por omisión de identidad. */
  public EconomicAccount {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(courseCohortId, "courseCohortId");
    if ((kind == Kind.STUDENT) != (studentId != null)) {
      throw new IllegalArgumentException("Identidad de cuenta inconsistente");
    }
  }

  /** Identificador determinista sin datos textuales del usuario.
   * @return identificador estable para todas las instancias */
  public UUID id() {
    return UUID.nameUUIDFromBytes((kind + ":" + courseCohortId + ":" + studentId).getBytes(StandardCharsets.UTF_8));
  }
}
