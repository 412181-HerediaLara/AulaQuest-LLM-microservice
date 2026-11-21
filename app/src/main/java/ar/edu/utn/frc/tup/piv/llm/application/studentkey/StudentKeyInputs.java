package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Validación y normalización de lo que el alumno envía con su key. */
final class StudentKeyInputs {
  private StudentKeyInputs() { }

  static List<String> normalized(List<String> providers) {
    List<String> out = new ArrayList<>();
    if (providers != null) {
      for (String provider : providers) {
        out.add(provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT));
      }
    }
    return out;
  }

  static String normalizedId(String providerId) {
    return providerId == null ? "" : providerId.trim().toLowerCase(Locale.ROOT);
  }

  static void rejectApiKeyProvider(StudentKeyProvider provider) {
    if (StudentKeyCatalog.CHATGPT_CODEX.equals(provider.id())) {
      throw CatalogCodes.unprocessable("La cuenta de ChatGPT se conecta desde el dispositivo, no con una key.",
          "api_key", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
  }

  static String requireKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank()) {
      throw CatalogCodes.unprocessable("Falta la key.", "api_key", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return apiKey;
  }
}
