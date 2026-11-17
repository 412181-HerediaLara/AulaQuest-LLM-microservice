package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Una nota propia del alumno: su fuente, el formato en que la escribió y su texto.
 * @param source la fuente, con su título como nombre y su estado de lectura
 * @param format formato en que está escrita
 * @param content texto tal como lo escribió el alumno */
public record NotebookNote(NotebookSource source, NoteFormat format, String content) {

  /** @param content texto de una nota
   * @return si tiene menos texto del que hace falta para servir de fuente */
  public static boolean tooShort(String content) {
    return content == null || content.strip().length() < NotebookUploads.MIN_TEXT_CHARS;
  }

  /** @param content texto de una nota
   * @return su huella SHA-256, que identifica el contenido y evita sumarlo dos veces */
  public static String hashOf(String content) {
    try {
      return HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }
}
