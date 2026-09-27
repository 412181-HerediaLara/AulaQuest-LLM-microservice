package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Value Object inmutable que representa el texto a moderar y sus invariantes de
 * longitud y contenido. */
public final class MessageContent {

  /** Longitud máxima permitida para el texto del mensaje, en caracteres. */
  public static final int MAX_LENGTH = 4096;

  /** Texto original del mensaje. */
  private final String text;
  /** Hash SHA-256 (hex) del texto, usado para deduplicación/auditoría sin
   * guardar el texto. */
  private final String contentHash;

  /** @param textParam texto del mensaje; no puede ser nulo, vacío ni exceder */
  public MessageContent(String textParam) {
    if (textParam == null || textParam.isBlank()) {
      throw new IllegalArgumentException("El texto del mensaje no puede estar vacío ni ser nulo.");
    }
    if (textParam.length() > MAX_LENGTH) {
      throw new IllegalArgumentException(
          "El texto del mensaje no puede exceder los " + MAX_LENGTH + " caracteres.");
    }
    this.text = textParam;
    this.contentHash = computeSha256(textParam);
  }

  /** @return texto original del mensaje */
  public String getText() {
    return text;
  }

  /** @return hash SHA-256 (hex) del texto */
  public String getContentHash() {
    return contentHash;
  }

  private static String computeSha256(String input) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Algoritmo SHA-256 no disponible en la plataforma", e);
    }
  }

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof MessageContent that && Objects.equals(text, that.text));
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(text);
  }

  @Override
  public String toString() {
    return "MessageContent[length=" + text.length() + ", hash=" + contentHash + "]";
  }
}
