package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Calcula el hash SHA-256 del contenido indexable para deduplicación.
 */
final class RagContentHasher {

  private RagContentHasher() { }

  /**
   * @param bytes contenido binario, o {@code null}
   * @param pages páginas extraídas para materiales sin archivo
   * @return el SHA-256 en hexadecimal, o {@code null} si no hay contenido
   */
  static String hash(byte[] bytes, List<ExtractedPage> pages) {
    byte[] payload;
    if (bytes != null && bytes.length > 0) {
      payload = bytes;
    } else {
      String text = pages == null ? ""
          : pages.stream().map(ExtractedPage::text).collect(Collectors.joining("\n\n"));
      payload = text.getBytes(StandardCharsets.UTF_8);
    }
    if (payload.length == 0) {
      return null;
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
