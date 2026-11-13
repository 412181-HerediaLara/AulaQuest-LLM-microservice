package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia de la ruta de pantalla de cada guía. */
public interface HelpFeatureRoutePort {

  /**
   * Ruta guardada de una guía.
   *
   * @param audience audiencia
   * @param titleKey título normalizado
   * @return ruta, si hay
   */
  Optional<String> findByTitleKey(HelpAudience audience, String titleKey);

  /**
   * Todas las rutas guardadas de una audiencia.
   *
   * @param audience audiencia
   * @return rutas guardadas
   */
  List<Stored> findAll(HelpAudience audience);

  /**
   * Inserta o actualiza rutas.
   *
   * @param audience audiencia
   * @param entries rutas a guardar
   * @param userId quien las cambia
   */
  void upsertAll(HelpAudience audience, List<Stored> entries, UUID userId);

  /**
   * Inserta las rutas que todavía no existen; las ya guardadas no se tocan.
   *
   * @param audience audiencia
   * @param entries rutas a guardar
   * @param userId quien las carga
   */
  void insertIfAbsent(HelpAudience audience, List<Stored> entries, UUID userId);

  /**
   * Borra la ruta de una guía.
   *
   * @param audience audiencia
   * @param titleKey título normalizado
   * @return cantidad borrada (0 o 1)
   */
  int delete(HelpAudience audience, String titleKey);

  /**
   * @param titleKey título normalizado
   * @param featureTitle título tal como se cargó
   * @param featureNumber número al cargar
   * @param route ruta de la app
   */
  record Stored(String titleKey, String featureTitle, String featureNumber, String route) {
  }
}
