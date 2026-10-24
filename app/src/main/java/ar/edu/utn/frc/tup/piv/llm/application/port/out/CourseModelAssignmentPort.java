package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persiste las asignaciones de modelo por curso (ADR-027 §4): sin fila, el
 * curso usa la configuración global; volver a la global es borrar la fila. */
public interface CourseModelAssignmentPort {
  /** @param course curso
   * @param function función en minúscula ({@code tutor}, {@code embedding}…)
   * @return la asignación del curso, si la reemplazó */
  Optional<Assignment> find(UUID course, String function);

  /** Reemplaza la asignación del curso para la función (principal y respaldos).
   * @param course curso
   * @param function función en minúscula
   * @param assignment principal, respaldos en orden y estado de activación
   * @param actor usuario que la cambia */
  void replace(UUID course, String function, Assignment assignment, UUID actor);

  /** Activa la asignación pendiente de calibración del curso, solo si su modelo
   * principal es el que se calibró (ADR-027, diseño §9.3).
   * @param course curso
   * @param function función en minúscula
   * @param deployment modelo con el que corrió la calibración activada
   * @return si había una asignación pendiente con ese modelo y quedó activa */
  boolean activatePending(UUID course, String function, UUID deployment);

  /** Vuelve a la configuración global (borra también los respaldos, en cascada).
   * @param course curso
   * @param function función en minúscula
   * @return si había una asignación del curso */
  boolean delete(UUID course, String function);

  /** Indicador "N cursos lo personalizan" de Modelos LLM.
   * @return qué cursos reemplazan cada función */
  List<CourseOverride> overrides();

  /** Datos para validar que un modelo se puede usar en un curso.
   * @param deploymentIds modelos a validar
   * @return estado, credencial, curso de la credencial y tipo de cada modelo */
  List<Candidate> candidates(List<UUID> deploymentIds);

  /** @param principal modelo principal
   * @param backups respaldos en orden de prioridad
   * @param activationState {@code ACTIVE} o {@code PENDING_CALIBRATION}
   * @param assignedBy quién la cambió por última vez (gana la última asignación)
   * @param assignedAt cuándo */
  record Assignment(UUID principal, List<UUID> backups, String activationState, UUID assignedBy,
      java.time.Instant assignedAt) {
    /** Copia defensiva de los respaldos. */
    public Assignment {
      backups = List.copyOf(backups);
    }

    /** Para guardar: quién y cuándo los pone la base.
     * @param principalParam modelo principal
     * @param backupsParam respaldos en orden
     * @param activationStateParam {@code ACTIVE} o {@code PENDING_CALIBRATION} */
    public Assignment(UUID principalParam, List<UUID> backupsParam, String activationStateParam) {
      this(principalParam, backupsParam, activationStateParam, null, null);
    }
  }

  /** @param function función en mayúscula
   * @param courseCohortId curso que la reemplaza
   * @param activationState estado de activación */
  record CourseOverride(String function, UUID courseCohortId, String activationState) { }

  /** @param id modelo
   * @param usable modelo y credencial habilitados y del mismo proveedor
   * @param key key del modelo, su curso y su dueño
   * @param kind {@code chat} o {@code embedding}
   * @param providerKey protocolo del modelo, para saber si está instalado
   * @param modelId id del modelo en el proveedor, o {@code null} si quien lo armó no lo informa */
  record Candidate(UUID id, boolean usable, CandidateKey key, String kind, String providerKey, String modelId) {
    // Modelo de una key global o del curso.
    /** @param idParam modelo
     * @param usableParam modelo y credencial habilitados, del mismo proveedor
     * @param credentialIdParam proveedor configurado
     * @param courseCohortIdParam curso de la credencial, o {@code null}
     * @param kindParam {@code chat} o {@code embedding}
     * @param providerKeyParam protocolo del modelo */
    public Candidate(UUID idParam, boolean usableParam, UUID credentialIdParam, UUID courseCohortIdParam,
        String kindParam, String providerKeyParam) {
      this(idParam, usableParam, new CandidateKey(credentialIdParam, courseCohortIdParam, null), kindParam,
          providerKeyParam, null);
    }

    /** @param idParam modelo
     * @param usableParam modelo y credencial habilitados, del mismo proveedor
     * @param keyParam key del modelo, su curso y su dueño
     * @param kindParam {@code chat} o {@code embedding}
     * @param providerKeyParam protocolo del modelo */
    public Candidate(UUID idParam, boolean usableParam, CandidateKey keyParam, String kindParam,
        String providerKeyParam) {
      this(idParam, usableParam, keyParam, kindParam, providerKeyParam, null);
    }

    /** @return proveedor configurado */
    public UUID credentialId() {
      return key.credentialId();
    }

    /** @return curso de la credencial, o {@code null} si no es del curso */
    public UUID courseCohortId() {
      return key.courseCohortId();
    }

    /** @return docente dueño de la key ("Mis keys"), o {@code null} */
    public UUID ownerUserId() {
      return key.ownerUserId();
    }
  }

  /** @param credentialId proveedor configurado
   * @param courseCohortId curso de la credencial, o {@code null}
   * @param ownerUserId docente dueño de la key ("Mis keys"), o {@code null} */
  record CandidateKey(UUID credentialId, UUID courseCohortId, UUID ownerUserId) { }
}
