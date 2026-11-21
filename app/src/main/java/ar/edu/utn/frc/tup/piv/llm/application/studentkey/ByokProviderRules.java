package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.KnownProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Policy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Reglas del pedido de un proveedor del catálogo, sin acceso a datos. */
final class ByokProviderRules {
  /** Largo máximo del nombre para mostrar (columna VARCHAR(80)). */
  private static final int MAX_LABEL = 80;
  /** Hosts con adaptador propio: no se cargan como "otro proveedor". */
  private static final Set<String> RESERVED_HOSTS = Set.of(ByokProviderId.CHATGPT_HOST, "api.anthropic.com",
      "generativelanguage.googleapis.com");

  /** Estado HTTP de un host con otra URL. */
  private static final int HTTP_CONFLICT = 409;

  private ByokProviderRules() { }

  static KnownProvider resolveKnown(ProviderDraft draft, List<KnownProvider> known) {
    boolean hasKnown = draft.knownId() != null && !draft.knownId().isBlank();
    boolean hasOther = (draft.label() != null && !draft.label().isBlank())
        || (draft.baseUrl() != null && !draft.baseUrl().isBlank());
    if (hasKnown == hasOther) {
      throw CatalogCodes.unprocessable("Indicá known_id, o bien label y base_url.", "known_id",
          hasKnown ? CatalogCodes.VALIDATION_INVALID_VALUE : CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (!hasKnown) {
      return null;
    }
    return known.stream().filter(candidate -> candidate.id().equals(draft.knownId().trim()))
        .findFirst().orElseThrow(() -> CatalogCodes.unprocessable("known_id no está en la lista de proveedores.",
            "known_id", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of()));
  }

  static String requireLabel(String label) {
    String value = label == null ? "" : label.trim();
    if (value.isEmpty()) {
      throw CatalogCodes.unprocessable("label es obligatorio.", "label", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (value.length() > MAX_LABEL) {
      throw CatalogCodes.unprocessable("label no puede superar los " + MAX_LABEL + " caracteres.", "label",
          CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_LABEL));
    }
    return value;
  }

  // Se guarda sin barra final; la base además exige https.
  static String requireUrl(String baseUrl, boolean insecure) {
    String url = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    String host = ByokProviderId.host(url);
    if (!StudentEndpointRules.acceptable(url, insecure) || host == null || RESERVED_HOSTS.contains(host)) {
      throw CatalogCodes.unprocessable("base_url no es una URL https pública de un servicio compatible con OpenAI.",
          "base_url", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    return url;
  }

  // El modelo recién cargado, ya marcado para el Agente de código; solo
  // lo no FORCED_NO_STORE se acepta (y por quién).
  static ByokModel marked(ByokModel created, RetentionClass retention, UUID actor, Instant now) {
    boolean accepted = retention != RetentionClass.FORCED_NO_STORE;
    return new ByokModel(created.deploymentId(), created.provider(), created.modelId(), created.displayName(), false,
        true, created.origin(), new Policy(retention, accepted, accepted ? actor : null, accepted ? now : null,
            ByokModelPort.PROBE_MODELS));
  }

  static void requireSameUrl(Optional<CatalogProvider> existing, String url) {
    if (existing.isPresent() && !existing.get().baseUrl().equals(url)) {
      throw CodedException.withStatus(HTTP_CONFLICT, CatalogCodes.CONFLICT,
          "Ese host ya es un proveedor con otra URL.");
    }
  }

  static void requireBelow(int count, int max, String field) {
    if (count >= max) {
      throw CatalogCodes.unprocessable("Se alcanzó el máximo de " + max + ".", field,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("max", max));
    }
  }
}
