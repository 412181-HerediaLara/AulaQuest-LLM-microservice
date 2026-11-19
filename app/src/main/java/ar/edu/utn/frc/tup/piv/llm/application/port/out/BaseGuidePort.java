package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideSource;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Versiones de la guía base del evaluador por organización y la que congeló
 * cada calibración. Una versión guardada nunca cambia. */
public interface BaseGuidePort {
  // Una versión nueva a guardar: organización, origen, texto, motivo, autor,
  // versión a la que vuelve (solo en un REVERT) y si cambió el piso.
  record NewVersion(UUID organizationId, BaseGuideSource source, String text, String reason, UUID author,
      Integer revertedFrom, boolean floorChanged) { }

  /**
   * @param organizationId organización
   * @return la versión vigente (la de número más alto), si la organización ya
   *     tiene alguna
   */
  Optional<BaseGuideVersion> latest(UUID organizationId);

  /** @param organizationId organización
   * @param number número de versión
   * @return esa versión, si existe */
  Optional<BaseGuideVersion> find(UUID organizationId, int number);

  /** @param organizationId organización
   * @return todas las versiones, de la más nueva a la más vieja */
  List<BaseGuideVersion> history(UUID organizationId);

  /**
   * Guarda una versión nueva con el número siguiente, en una transacción que
   * serializa a quienes guardan para la misma organización.
   * @param version lo que se guarda
   * @param expectedLatest número de la vigente que el que guarda leyó (0 si no
   *     había)
   * @return la versión guardada, o vacío si la vigente ya no es la esperada
   */
  Optional<BaseGuideVersion> append(NewVersion version, int expectedLatest);

  /** @param runId calibración
   * @return la versión con la que se certificó, si la calibración la congeló */
  Optional<BaseGuideVersion> frozenFor(UUID runId);

  /** @param courseId curso
   * @param runId calibración
   * @return si esa calibración es la que rige hoy la evaluación del curso */
  boolean governs(UUID courseId, UUID runId);

  /**
   * Registra la versión con la que se certifica una calibración; no pisa una ya
   * congelada.
   * @param runId calibración
   * @param version versión congelada (ya guardada)
   */
  void freeze(UUID runId, BaseGuideVersion version);
}
