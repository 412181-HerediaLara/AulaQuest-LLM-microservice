package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Interruptores de las keys de alumnos: el de la organización y el de cada
 * proveedor. Sin fila, la organización está apagada y el proveedor habilitado. */
public interface StudentKeySettingsPort {
  /** @param organizationId organización
   * @return la fila del interruptor, si existe */
  Optional<Settings> find(UUID organizationId);

  /** Crea o reemplaza la fila del interruptor por organización.
   * @param settings estado a guardar */
  void save(Settings settings);

  /** @param organizationId organización
   * @return si los profesores pueden agregar al catálogo; sin fila, no */
  boolean teachersCanAdd(UUID organizationId);

  /** Guarda el interruptor de los profesores sin tocar el de la organización.
   * @param organizationId organización
   * @param allowed si los profesores pueden agregar
   * @param actor quien lo cambia
   * @param at instante del cambio */
  void saveTeachersCanAdd(UUID organizationId, boolean allowed, UUID actor, Instant at);

  /** @param organizationId organización
   * @return solo los proveedores con fila guardada y su estado */
  Map<String, Boolean> providers(UUID organizationId);

  /** Crea o reemplaza el interruptor de un proveedor.
   * @param organizationId organización
   * @param provider identificador público del proveedor
   * @param enabled si queda habilitado
   * @param actor quien lo cambia
   * @param at instante del cambio */
  void saveProvider(UUID organizationId, String provider, boolean enabled, UUID actor, Instant at);

  // - organizationId: organización
  // - enabled: si los alumnos usan sus keys
  // - disabledReason: motivo del apagado automático, o null
  // - updatedBy: quien lo cambió; null si lo apagó el sistema
  // - updatedAt: cuándo se cambió
  record Settings(UUID organizationId, boolean enabled, String disabledReason, UUID updatedBy, Instant updatedAt) { }
}
