package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;

/** Versión del conjunto de skills activas de un curso: huella SHA-256 de sus
 * claves e instrucciones, igual para el mismo conjunto en cualquier orden.
 * @param hash huella hexadecimal del conjunto */
public record EvaluatorSkillSetVersion(String hash) {

  /** Separa la clave de la instrucción dentro de una skill. */
  private static final char FIELD_SEPARATOR = '\u0000';
  /** Separa una skill de la siguiente. */
  private static final char SKILL_SEPARATOR = '\u0001';

  /** Skill activa tal como la ve el evaluador.
   * @param skillKey clave única de la skill.
   * @param systemInstruction instrucción de sistema de la skill. */
  public record Skill(String skillKey, String systemInstruction) { }

  /** Calcula la versión de un conjunto de skills activas.
   * @param skills skills activas del curso, en cualquier orden.
   * @return la versión del conjunto; el conjunto vacío tiene la suya. */
  public static EvaluatorSkillSetVersion of(Collection<Skill> skills) {
    MessageDigest digest = sha256();
    skills.stream()
        .sorted(Comparator.comparing(Skill::skillKey))
        .forEach(skill -> digest.update(encode(skill)));
    return new EvaluatorSkillSetVersion(HexFormat.of().formatHex(digest.digest()));
  }

  private static byte[] encode(Skill skill) {
    String instruction = skill.systemInstruction() == null ? "" : skill.systemInstruction();
    String text = skill.skillKey() + FIELD_SEPARATOR + instruction + SKILL_SEPARATOR;
    return text.getBytes(StandardCharsets.UTF_8);
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }
}
