package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Activaciones de la key personal de un docente por curso (V175, V187) y lo
 * que hace falta leer para usarla: el gasto del alumno y su tope. */
public interface PersonalKeyActivationPort {
  /** @param course curso
   * @param use función de la key personal
   * @param owner docente; solo cuenta si el uso es por docente (el
   *     generador): los demás son uno por curso, sea de quien sea, y no lo
   *     tienen en cuenta (puede ser {@code null})
   * @return la activación de ese uso en ese curso */
  Optional<Activation> find(UUID course, PersonalKeyUse use, UUID owner);

  /** @param course curso
   * @return todas las activaciones habilitadas del curso, sin importar el uso
   *     ni el dueño */
  List<Activation> findAll(UUID course);

  /** Activa el modelo de una key propia. Un uso por curso reemplaza el del curso:
   * la anterior se desactiva (evento REPLACED) y la nueva es otra fila.
   * @param owner docente dueño de la key
   * @param course curso
   * @param use función de la key personal
   * @param deploymentId modelo de la key */
  void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId);

  /** @param course curso
   * @param use función de la key personal
   * @param owner docente que la desactiva (en un uso por curso, solo el actor)
   * @return si había una habilitada (baja lógica: la fila se conserva) */
  boolean delete(UUID course, PersonalKeyUse use, UUID owner);

  /** Al quitar una key: sus activaciones se desactivan (AUTO_DEACTIVATED).
   * @param credentialId key personal
   * @return cuántas había habilitadas */
  int deleteByCredential(UUID credentialId);

  /** Al quitar un modelo de una key: se desactivan sus activaciones.
   * @param deploymentId modelo
   * @return cuántas había habilitadas */
  int deleteByDeployment(UUID deploymentId);

  /** El docente dejó de poder escribir en el curso: sus activaciones habilitadas
   * ahí se desactivan (baja lógica, evento AUTO_DEACTIVATED). Idempotente.
   * @param owner docente dueño de las activaciones
   * @param course curso
   * @param cause causa, queda como motivo de la baja
   * @return cuántas había habilitadas */
  int deactivateByMembership(UUID owner, UUID course, String cause);

  /** @return las activaciones habilitadas de todos los cursos (para reconciliar) */
  List<Enabled> listEnabled();

  /** Desactiva una activación habilitada (AUTO_DEACTIVATED); si otro proceso
   * la tiene tomada, la saltea.
   * @param id activación
   * @param cause causa, queda como motivo de la baja
   * @return si estaba habilitada y la desactivó */
  boolean deactivateEnabled(UUID id, String cause);

  /** @param course curso
   * @param student alumno
   * @return lo que el alumno gastó en el curso con las keys personales de los
   *     docentes en lo que él ve y se identifica por alumno: tutor (con el
   *     clasificador), @agente y evaluador. Los correctores no llevan alumno
   *     en su contrato y no se cuentan */
  BigDecimal personalKeySpend(UUID course, UUID student);

  /** @param course curso
   * @param student alumno
   * @return la última asignación del alumno, o vacío si no tiene */
  Optional<BigDecimal> studentAllocation(UUID course, UUID student);

  /** @param course curso
   * @param credentialId key
   * @param since desde cuándo mirar
   * @return la última llamada fallida con esa key en el curso */
  Optional<Instant> lastFailure(UUID course, UUID credentialId, Instant since);

  /** @param course curso
   * @param credentialIds keys personales de las que se busca la última falla
   * @param since desde cuándo
   * @return la última falla de cada key, por id; las que no fallaron no aparecen */
  Map<UUID, Instant> lastFailures(UUID course, Collection<UUID> credentialIds, Instant since);

  /** @param id activación
   * @param organization organización del curso
   * @param owner docente dueño
   * @param course curso
   * @param function función de la key personal */
  record Enabled(UUID id, UUID organization, UUID owner, UUID course, String function) { }

  /** @param owner docente que la activó
   * @param course curso
   * @param use función de la key personal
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
