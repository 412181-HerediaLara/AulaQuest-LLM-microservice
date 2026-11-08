package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.Objects;
import java.util.UUID;

/** Alcance de una key de proveedor: global (admin), de un curso (ADR-027) o de
 * un docente, que la usa en cualquier curso donde sea docente activo ("Mis
 * keys", HU 10110).
 * @param courseCohortId curso dueño, o {@code null}
 * @param ownerUserId docente dueño, o {@code null} */
public record CredentialScope(UUID courseCohortId, UUID ownerUserId) {

  /** @return el alcance global: las keys sin curso ni dueño de una organización */
  public static CredentialScope global() {
    return new CredentialScope(null, null);
  }

  /** @return si alcanza a toda la organización,
   * y no solo a un curso o a un docente */
  public boolean organizationWide() {
    return courseCohortId == null && ownerUserId == null;
  }

  /** @param course curso, o {@code null} para el alcance global
   * @return el alcance del curso */
  public static CredentialScope course(UUID course) {
    return new CredentialScope(course, null);
  }

  /** @param owner docente dueño
   * @return el alcance de las keys de ese docente */
  public static CredentialScope owner(UUID owner) {
    return new CredentialScope(null, Objects.requireNonNull(owner, "owner"));
  }

  /** @param credentialCourse curso de la credencial, o {@code null}
   * @param credentialOwner dueño de la credencial, o {@code null}
   * @return si la credencial pertenece a este alcance */
  public boolean owns(UUID credentialCourse, UUID credentialOwner) {
    return Objects.equals(courseCohortId, credentialCourse) && Objects.equals(ownerUserId, credentialOwner);
  }
}
