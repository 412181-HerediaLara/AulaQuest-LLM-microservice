package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/** Identificador público y estable de un proveedor de key del alumno, del
 * despliegue del ADMIN: gemini, anthropic, openai (api.openai.com) o, en otro
 * host compatible, el host (y puerto si no es el 443) con lo que no sea letra
 * o dígito pasado a guion (api-groq-com). Apto para URL, hasta 32 caracteres;
 * un host largo se corta y lleva el hash. */
public final class ByokProviderId {
  /** Protocolo de OpenAI y de todo servicio con su contrato. */
  public static final String OPENAI_COMPATIBLE = "openai-compatible";
  /** Protocolo de Gemini. */
  public static final String GEMINI = "gemini";
  /** Protocolo de Anthropic. */
  public static final String ANTHROPIC = "anthropic";
  /** Protocolo y nombre público de la cuenta de ChatGPT del alumno. */
  public static final String CHATGPT_CODEX = "chatgpt-codex";
  /** Host único de la cuenta de ChatGPT. */
  public static final String CHATGPT_HOST = "chatgpt.com";
  /** Largo máximo del identificador (columna VARCHAR(32)). */
  private static final int MAX_LENGTH = 32;
  /** Largo del sufijo con el hash de un host largo. */
  private static final int HASH_LENGTH = 8;
  /** Puerto por defecto de https. */
  private static final int HTTPS_PORT = 443;
  /** Nombres para mostrar de los hosts conocidos. */
  private static final Map<String, String> LABELS = Map.of(
      "api.groq.com", "Groq", "api.deepseek.com", "DeepSeek", "openrouter.ai", "OpenRouter",
      "api.mistral.ai", "Mistral", "api.together.xyz", "Together", "api.x.ai", "xAI");

  private ByokProviderId() { }

  /** @param baseUrl URL base, o {@code null}
   * @return el host en minúscula, o {@code null} si no hay URL con host */
  public static String host(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) {
      return null;
    }
    try {
      String host = URI.create(baseUrl.trim()).getHost();
      return host == null ? null : host.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }

  /** @param providerKey protocolo del despliegue
   * @param baseUrl URL base del despliegue, o {@code null}
   * @return el identificador, o {@code null} si el despliegue no tiene uno
   *     derivable (protocolo no admitido o URL sin host) */
  public static String of(String providerKey, String baseUrl) {
    if (GEMINI.equals(providerKey) || ANTHROPIC.equals(providerKey) || CHATGPT_CODEX.equals(providerKey)) {
      return providerKey;
    }
    String host = host(baseUrl);
    if (!OPENAI_COMPATIBLE.equals(providerKey) || host == null) {
      return null;
    }
    if (RetentionClass.OPENAI_HOST.equals(host)) {
      return "openai";
    }
    int port = URI.create(baseUrl.trim()).getPort();
    String raw = port > 0 && port != HTTPS_PORT ? host + "-" + port : host;
    String slug = raw.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    if (slug.length() <= MAX_LENGTH) {
      return slug;
    }
    String head = slug.substring(0, MAX_LENGTH - HASH_LENGTH - 1).replaceAll("-+$", "");
    return head + "-" + hash(raw);
  }

  /** @param catalogProviderId id público de un proveedor del catálogo
   * @return el adaptador de sus modelos: nativo para gemini y anthropic,
   *     si no OpenAI-compatible */
  public static String adapterOf(String catalogProviderId) {
    return GEMINI.equals(catalogProviderId) || ANTHROPIC.equals(catalogProviderId)
        ? catalogProviderId : OPENAI_COMPATIBLE;
  }

  /** @param providerKey deployment protocol
   * @param baseUrl deployment URL
   * @return destination host, including fixed-provider hosts */
  public static String destinationHost(String providerKey, String baseUrl) {
    return switch (providerKey) {
      case GEMINI -> "generativelanguage.googleapis.com";
      case ANTHROPIC -> "api.anthropic.com";
      case CHATGPT_CODEX -> CHATGPT_HOST;
      default -> host(baseUrl);
    };
  }

  /** @param id public identifier
   * @param providerKey deployment protocol
   * @param baseUrl deployment URL
   * @return whether a reserved identifier belongs to this provider */
  public static boolean reservedForAnother(String id, String providerKey, String baseUrl) {
    return switch (id) {
      case "openai" -> !OPENAI_COMPATIBLE.equals(providerKey) || !RetentionClass.OPENAI_HOST.equals(host(baseUrl));
      case GEMINI -> !GEMINI.equals(providerKey);
      case ANTHROPIC -> !ANTHROPIC.equals(providerKey);
      case CHATGPT_CODEX -> !CHATGPT_CODEX.equals(providerKey);
      default -> false;
    };
  }

  /** @param providerKey protocolo del despliegue
   * @param baseUrl URL base del despliegue, o {@code null}
   * @return el nombre para mostrar */
  public static String label(String providerKey, String baseUrl) {
    return switch (providerKey == null ? "" : providerKey) {
      case GEMINI -> "Google Gemini";
      case ANTHROPIC -> "Anthropic";
      case CHATGPT_CODEX -> "ChatGPT (Codex)";
      default -> labelOfHost(host(baseUrl));
    };
  }

  private static String labelOfHost(String host) {
    if (host == null) {
      return OPENAI_COMPATIBLE;
    }
    return RetentionClass.OPENAI_HOST.equals(host) ? "OpenAI" : LABELS.getOrDefault(host, host);
  }

  private static String hash(String value) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest).substring(0, HASH_LENGTH);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 no está disponible", missing);
    }
  }
}
