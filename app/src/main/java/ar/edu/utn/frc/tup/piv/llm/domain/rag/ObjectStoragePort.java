package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Optional;

/** Almacenamiento de objetos para las imágenes extraídas (HU #3989, tarea
 * 3994). Aísla el backend concreto (local en el laboratorio, S3/MinIO en
 * plataforma) detrás de un puerto. Los binarios nunca van a Postgres. */
public interface ObjectStoragePort {
  /** @param content bytes de la imagen
   * @param key clave destino dentro del bucket
   * @return la referencia del objeto guardado, o vacío si el almacenamiento
   *     está apagado */
  Optional<String> put(byte[] content, String key);

  /** @return un almacenamiento que no persiste nada (deshabilitado) */
  static ObjectStoragePort noop() {
    return (content, key) -> Optional.empty();
  }
}
