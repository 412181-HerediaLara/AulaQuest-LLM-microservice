package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Optional;

/** Copia temporal de un material descargado al recibir su evento, hasta que el
 * worker lo indexa (contrato de material v1.3.0). La URL prefirmada de Cursos
 * vence a los 30 minutos y el worker procesa de a un material: con una cola de
 * archivos grandes, el último llegaba a descargar con la URL ya vencida. Con la
 * copia, la descarga ocurre mientras la URL sigue vigente. Pura y sin Spring. */
public interface MaterialStagingPort {

  /** @param materialId id del material en Cursos
   * @param version versión publicada
   * @return la clave de la copia, estable para el mismo material y versión */
  static String key(String materialId, int version) {
    return materialId + "-v" + version;
  }

  /** Guarda la copia; un fallo se registra y no se propaga (el worker descarga
   * por la URL como antes).
   * @param key clave de {@link #key(String, int)}
   * @param bytes contenido descargado */
  void put(String key, byte[] bytes);

  /** @param key clave de {@link #key(String, int)}
   * @return el contenido guardado, o vacío si no hay copia */
  Optional<byte[]> get(String key);

  /** @param sizeBytes tamaño declarado del material
   * @return {@code true} si hoy hay lugar para guardar una copia de ese tamaño;
   *     sin lugar, conviene no descargar de antemano */
  boolean accepts(long sizeBytes);

  /** Borra la copia, si existe.
   * @param key clave de {@link #key(String, int)} */
  void delete(String key);

  /** @return un staging que no guarda nada: el worker siempre descarga */
  static MaterialStagingPort disabled() {
    return new MaterialStagingPort() {
      @Override
      public void put(String key, byte[] bytes) {
        // Sin staging: no se guarda la copia.
      }

      @Override
      public Optional<byte[]> get(String key) {
        return Optional.empty();
      }

      @Override
      public boolean accepts(long sizeBytes) {
        return false;
      }

      @Override
      public void delete(String key) {
        // Sin staging: no hay copia que borrar.
      }
    };
  }
}
