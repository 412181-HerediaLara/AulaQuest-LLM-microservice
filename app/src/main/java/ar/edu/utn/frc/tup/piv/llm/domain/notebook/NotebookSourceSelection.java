package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.List;
import java.util.UUID;

/** Qué fuentes usa una conversación del cuaderno: los documentos del curso, o
 * {@code null} para todo el material (igual que en la pregunta), y las
 * fuentes propias del alumno. Sin repetidas y en el orden en que se eligieron.
 * @param documentIds documentos del curso, o {@code null} para todo el material
 * @param ownSourceIds fuentes propias elegidas */
public record NotebookSourceSelection(List<UUID> documentIds, List<UUID> ownSourceIds) {
  /** La selección de una conversación que todavía no eligió nada. */
  public static final NotebookSourceSelection ALL = new NotebookSourceSelection(null, List.of());

  /** Copia defensiva, sin repetidas. */
  public NotebookSourceSelection {
    documentIds = distinct(documentIds, null);
    ownSourceIds = distinct(ownSourceIds, List.of());
  }

  // Sin repetidas; si no hay lista, el valor de reemplazo.
  private static List<UUID> distinct(List<UUID> ids, List<UUID> whenMissing) {
    return ids == null ? whenMissing : ids.stream().distinct().toList();
  }
}
