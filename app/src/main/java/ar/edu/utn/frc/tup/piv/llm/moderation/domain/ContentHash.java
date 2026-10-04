package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Huella del texto de un candidato (EP-08): la que se guarda en
 * {@code content_hash} en lugar del texto (E-7). Es una sola para todo el
 * moderador: el servicio de decisión y el worker de re-moderación la comparten,
 * así una clave repetida con el mismo candidato se reconoce también después de
 * que el veredicto diferido reemplazó al PENDING. Dominio puro. */
public final class ContentHash {

  /** Largo en hexadecimal de un SHA-256. */
  public static final int HEX_LENGTH = 64;
  /** Hexadecimal en minúscula, como lo escribe {@link HexFormat}. */
  private static final Pattern HEX_LOWER = Pattern.compile("[0-9a-f]+");

  private ContentHash() { }

  /** @param text texto a resumir, puede ser {@code null}
   * @return SHA-256 en hexadecimal (64 caracteres), o vacío si el texto es
   *     {@code null}; nunca el texto */
  public static String sha256(String text) {
    if (text == null) {
      return "";
    }
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible en la JVM", e);
    }
  }

  /** @param stored huella guardada de una decisión anterior
   * @return true si es un SHA-256 (las decisiones v1.1 guardaban otra cosa y no
   *     se pueden comparar) */
  public static boolean isSha256(String stored) {
    return stored != null
        && stored.length() == HEX_LENGTH
        && HEX_LOWER.matcher(stored).matches();
  }
}
