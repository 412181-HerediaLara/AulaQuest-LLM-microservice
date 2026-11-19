package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aplica a un bundle el destino que el docente eligió en la plataforma. Manda
 * el destino elegido: si el archivo no dice {@code kind} o {@code challenge_id}
 * se completan con él; si dice otro destino, es un error con su ruta. Este
 * servicio no conoce los nombres de los desafíos (son de otro tema): el error
 * lleva los ids como parámetros y quien muestra el mensaje los nombra.
 */
final class BundleTargetResolver {
  /** El archivo es para otro destino que el elegido. */
  static final String TARGET_MISMATCH = "BUNDLE_TARGET_MISMATCH";
  /** Campo de la raíz con el tipo de destino. */
  private static final String KIND = "kind";
  /** Campo de la raíz con el desafío. */
  private static final String CHALLENGE_ID = "challenge_id";
  /** Campo de la raíz con la versión del esquema. */
  private static final String SCHEMA_VERSION = "schema_version";

  private BundleTargetResolver() {
  }

  /**
   * El bundle ya con el destino aplicado, o los errores de destino.
   *
   * @param bundle el bundle a leer (el original si no hubo cambios)
   * @param errors errores de destino; vacío si no hay
   */
  record Resolution(JsonNode bundle, List<BundleViolation> errors) { }

  /**
   * Como {@link #resolve}, pero un destino distinto es una excepción.
   *
   * @param bundle bundle tal como llegó
   * @param target destino elegido; nulo si el archivo decide
   * @return el bundle con el destino aplicado
   */
  static JsonNode apply(JsonNode bundle, BundleTarget target) {
    Resolution resolved = resolve(bundle, target);
    if (!resolved.errors().isEmpty()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, resolved.errors());
    }
    return resolved.bundle();
  }

  /**
   * @param bundle bundle tal como llegó
   * @param target destino elegido; nulo si el docente no eligió (el archivo manda)
   * @return el bundle con el destino aplicado, o el error de destino distinto
   */
  static Resolution resolve(JsonNode bundle, BundleTarget target) {
    if (target == null || bundle == null || !bundle.isObject()) {
      return new Resolution(bundle, List.of());
    }
    JsonNode schema = bundle.get(SCHEMA_VERSION);
    if (schema != null && schema.isIntegralNumber() && schema.intValue() == RubricBundleV2.SCHEMA_VERSION) {
      return resolveV2((ObjectNode) bundle, target);
    }
    if (schema != null && schema.isIntegralNumber() && target.kind() == BundleKind.CHALLENGE) {
      // El formato 1 no tiene desafíos: es siempre de un curso entero.
      return mismatch(bundle, "/" + SCHEMA_VERSION, BundleKind.COURSE, null, target);
    }
    return new Resolution(bundle, List.of());
  }

  private static Resolution resolveV2(ObjectNode bundle, BundleTarget target) {
    JsonNode kind = bundle.get(KIND);
    JsonNode challenge = bundle.get(CHALLENGE_ID);
    boolean hasKind = present(kind);
    boolean hasChallenge = present(challenge);
    if (hasKind && !kind.isTextual() || hasChallenge && !challenge.isTextual()) {
      // Un valor que no es texto lo cuenta el lector del esquema, con su ruta.
      return new Resolution(bundle, List.of());
    }
    BundleKind fileKind = fileKind(hasKind ? kind.asText() : null, hasChallenge);
    if (hasKind && fileKind == null) {
      return new Resolution(bundle, List.of());
    }
    String fileChallenge = hasChallenge ? challenge.asText() : null;
    if (differs(fileKind, fileChallenge, target)) {
      String path = fileKind != target.kind() && hasKind ? "/" + KIND : "/" + CHALLENGE_ID;
      return mismatch(bundle, path, fileKind, fileChallenge, target);
    }
    ObjectNode completed = bundle.deepCopy();
    completed.put(KIND, target.kind().name());
    if (target.kind() == BundleKind.CHALLENGE) {
      completed.put(CHALLENGE_ID, target.challengeId().toString());
    }
    return new Resolution(completed, List.of());
  }

  private static boolean present(JsonNode node) {
    return node != null && !node.isNull();
  }

  // Lo que el archivo dice de sí mismo; nulo si no dice nada.
  private static BundleKind fileKind(String kindText, boolean hasChallenge) {
    if (kindText != null) {
      return kindOf(kindText);
    }
    return hasChallenge ? BundleKind.CHALLENGE : null;
  }

  private static boolean differs(BundleKind fileKind, String fileChallenge, BundleTarget target) {
    boolean otherKind = fileKind != null && fileKind != target.kind();
    return otherKind || target.kind() == BundleKind.CHALLENGE && fileChallenge != null
        && !fileChallenge.equalsIgnoreCase(target.challengeId().toString());
  }

  private static BundleKind kindOf(String text) {
    for (BundleKind candidate : BundleKind.values()) {
      if (candidate.name().equals(text)) {
        return candidate;
      }
    }
    return null;
  }

  private static Resolution mismatch(JsonNode bundle, String path, BundleKind fileKind, String fileChallenge,
      BundleTarget target) {
    Map<String, Object> params = new HashMap<>();
    params.put("file_kind", fileKind.name());
    params.put("file_challenge_id", fileChallenge);
    params.put("target_kind", target.kind().name());
    params.put("target_challenge_id", target.challengeId() == null ? null : target.challengeId().toString());
    String file = fileKind == BundleKind.CHALLENGE ? "otro desafío" : "el curso completo";
    String chosen = target.kind() == BundleKind.CHALLENGE ? "un desafío puntual" : "el curso completo";
    String message = "Este archivo es para " + file + " y estás calibrando " + chosen
        + ". Descargá el paquete desde la calibración de lo que elegiste y pedile a la IA que lo arme de nuevo";
    return new Resolution(bundle, List.of(new BundleViolation(path, TARGET_MISMATCH, message, params)));
  }
}
