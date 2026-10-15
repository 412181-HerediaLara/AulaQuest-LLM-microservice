package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Computes canonical lowercase SHA-256 profile hashes. */
public final class ProfileHash {
  private ProfileHash() { }

  /** @param canonicalJson compact canonical UTF-8 JSON
   * @return SHA-256 as 64 lowercase hexadecimal characters */
  public static String sha256(String canonicalJson) {
    if (canonicalJson == null) {
      throw new IllegalArgumentException("canonical profile is required");
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(canonicalJson.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 is unavailable", unavailable);
    }
  }
}
