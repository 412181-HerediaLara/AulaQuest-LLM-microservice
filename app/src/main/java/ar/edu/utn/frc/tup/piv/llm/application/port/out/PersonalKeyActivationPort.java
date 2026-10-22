package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Activaciones de la key personal de un docente por curso (V168) y lo que hace
 * falta leer para usarla: el gasto del alumno con el tutor personal y su tope. */
public interface PersonalKeyActivationPort {
  /** @param course curso
   * @param owner docente
   * @return la activación del generador de ese docente en ese curso */
  Optional<Activation> generator(UUID course, UUID owner);

  /** @param course curso
   * @return la activación del tutor del curso, sea del docente que sea */
  Optional<Activation> tutor(UUID course);

  /** Activa el modelo de una key propia. El tutor reemplaza el del curso.
   * @param owner docente dueño de la key
   * @param course curso
   * @param use generador o tutor
   * @param deploymentId modelo de la key */
  void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId);

  /** @param course curso
   * @param use generador o tutor
   * @param owner docente; para el tutor no se tiene en cuenta
   * @return si había una activación */
  boolean delete(UUID course, PersonalKeyUse use, UUID owner);

  /** Al quitar una key: sus activaciones dejan de existir.
   * @param credentialId key personal
   * @return cuántas había */
  int deleteByCredential(UUID credentialId);

  /** Al quitar un modelo de una key: sus activaciones dejan de existir.
   * @param deploymentId modelo
   * @return cuántas había */
  int deleteByDeployment(UUID deploymentId);

  /** @param course curso
   * @param student alumno
   * @return lo que el alumno gastó en el curso con el tutor de una key personal */
  BigDecimal personalTutorSpend(UUID course, UUID student);

  /** @param course curso
   * @param student alumno
   * @return la última asignación del alumno, o vacío si no tiene */
  Optional<BigDecimal> studentAllocation(UUID course, UUID student);

  /** @param course curso
   * @param credentialId key
   * @param since desde cuándo mirar
   * @return la última llamada fallida con esa key en el curso */
  Optional<Instant> lastFailure(UUID course, UUID credentialId, Instant since);

  /** @param owner docente que la activó
   * @param course curso
   * @param use generador o tutor
   * @param model el modelo y su key
   * @param updatedAt cuándo se activó */
  record Activation(UUID owner, UUID course, PersonalKeyUse use, Model model, Instant updatedAt) {
    /** @return si se puede usar y la key sigue siendo de quien la activó */
    public boolean usable() {
      return model.usable() && owner.equals(model.credentialOwner());
    }
  }

  /** @param deployment modelo
   * @param archived si el modelo se quitó de su key
   * @param credentialId key
   * @param credentialName nombre de la key
   * @param credentialState estado de la key
   * @param credentialOwner dueño de la key, o {@code null} si no es personal */
  record Model(ModelDeploymentSummary deployment, boolean archived, UUID credentialId, String credentialName,
      String credentialState, UUID credentialOwner) {
    /** @return si el modelo está habilitado y su key activa */
    public boolean usable() {
      return "ENABLED".equals(deployment.state()) && !archived && "ACTIVE".equals(credentialState);
    }
  }
}
