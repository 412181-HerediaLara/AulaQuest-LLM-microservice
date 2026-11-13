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
  default void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId) {
    put(owner, course, use, deploymentId, Settings.NONE);
  }

  // Lo mismo que el put anterior, guardando términos aceptados y tope por alumno.
  /** @param owner docente dueño de la key
   * @param course curso
   * @param use función de la key personal
   * @param deploymentId modelo de la key
   * @param settings términos aceptados y tope por alumno de la nueva */
  void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId, Settings settings);

  // Cambia el tope por alumno de la activación del dueño (evento CAP_CHANGED).
  /** @param course curso
   * @param use función de la key personal
   * @param owner dueño de la activación
   * @param capUsd tope en USD, o {@code null} para quitarlo
   * @param capPeriod período del tope, o {@code null} si no hay tope
   * @return si había una activación habilitada del dueño */
  boolean updateStudentCap(UUID course, PersonalKeyUse use, UUID owner, BigDecimal capUsd, String capPeriod);

  // Baja lógica con actor y motivo explícitos (GESTOR o ADMIN, no el dueño).
  /** @param course curso
   * @param use función de la key personal
   * @param owner dueño a dar de baja; {@code null} en un uso por curso
   * @param actor quien la desactiva
   * @param reason motivo, guardado en {@code deactivation_reason}
   * @return la baja, o vacío si no había una habilitada */
  Optional<Deactivated> deactivateAs(UUID course, PersonalKeyUse use, UUID owner, UUID actor, String reason);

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

  /** @param course curso
   * @param student alumno
   * @return lo que el alumno gastó en el curso con las keys personales de los
   *     docentes en lo que él ve y se identifica por alumno: tutor (con el
   *     clasificador), @agente y evaluador. Los correctores no llevan alumno
   *     en su contrato y no se cuentan */
  BigDecimal personalKeySpend(UUID course, UUID student);

  /** @param course curso
   * @param student alumno
   * @param since desde cuándo cuenta el gasto; {@code null}: todo el historial
   * @return lo mismo que {@link #personalKeySpend(UUID, UUID)} en el período */
  BigDecimal personalKeySpend(UUID course, UUID student, Instant since);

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

  /** @param owner docente que la activó
   * @param course curso
   * @param use función de la key personal
   * @param model el modelo y su key
   * @param updatedAt cuándo se activó
   * @param settings términos aceptados y tope por alumno */
  record Activation(UUID owner, UUID course, PersonalKeyUse use, Model model, Instant updatedAt, Settings settings) {
    /** Activación sin términos ni tope por alumno.
     * @param ownerParam docente que la activó
     * @param courseParam curso
     * @param useParam función de la key personal
     * @param modelParam el modelo y su key
     * @param updatedAtParam cuándo se activó */
    public Activation(UUID ownerParam, UUID courseParam, PersonalKeyUse useParam, Model modelParam,
        Instant updatedAtParam) {
      this(ownerParam, courseParam, useParam, modelParam, updatedAtParam, Settings.NONE);
    }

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

  /** Lo que el docente fija al activar. Sin tope propio rige la regla histórica.
   * @param studentCapUsd tope por alumno en USD, o {@code null}
   * @param studentCapPeriod MONTH, WEEK o COURSE; {@code null} si no hay tope
   * @param termsVersion términos que aceptó, o {@code null} antes de V247
   * @param termsAcceptedAt cuándo los aceptó */
  record Settings(BigDecimal studentCapUsd, String studentCapPeriod, String termsVersion, Instant termsAcceptedAt) {
    /** Sin términos ni tope. */
    public static final Settings NONE = new Settings(null, null, null, null);

    /** @return si la activación tiene un tope propio por alumno */
    public boolean hasStudentCap() {
      return studentCapUsd != null && studentCapPeriod != null;
    }
  }

  /** @param course curso
   * @param function función dada de baja
   * @param owner dueño de la activación
   * @param deactivatedAt cuándo se dio de baja
   * @param deactivatedBy quién
   * @param reason motivo */
  record Deactivated(UUID course, String function, UUID owner, Instant deactivatedAt, UUID deactivatedBy,
      String reason) { }
}
