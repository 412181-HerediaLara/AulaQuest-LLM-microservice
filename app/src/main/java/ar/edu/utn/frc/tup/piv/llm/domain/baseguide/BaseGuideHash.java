package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Hash estable del texto de una guía: el texto se normaliza (saltos de línea
 * y espacios al borde) para que dos copias iguales den el mismo hash. */
public final class BaseGuideHash {
  private BaseGuideHash() { }

  /** @param text texto de la guía
   * @return SHA-256 en hexadecimal del texto normalizado */
  public static String of(String text) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(normalize(text).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 no disponible", unavailable);
    }
  }

  /** @param text texto de la guía
   * @return el texto con saltos de línea unificados y sin espacios al borde */
  public static String normalize(String text) {
    return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n').strip();
  }
}
