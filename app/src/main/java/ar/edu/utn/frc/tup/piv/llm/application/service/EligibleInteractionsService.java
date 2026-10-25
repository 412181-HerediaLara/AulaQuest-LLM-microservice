package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Evidencia real para golden sets. Sin una fuente de contexto persistido,
 * el catálogo se mantiene deshabilitado; nunca se reemplaza con muestras. */
@Service
public class EligibleInteractionsService {
  /** Solicitud explícita de activar una fuente real todavía no disponible. */
  private final boolean enabled;

  /** @param enabledParam habilitación de la fuente real de evidencia */
  public EligibleInteractionsService(
      @Value("${llm.golden-set.eligible-interactions-enabled:false}") boolean enabledParam) {
    this.enabled = enabledParam;
  }

  /** @param courseId cohorte propietaria de la evidencia
   * @return vacío mientras no exista una fuente real de contexto del desafío */
  public List<EligibleInteractionSummary> listEligible(UUID courseId) {
    requireAvailableSource();
    return List.of();
  }

  /** @param courseId cohorte propietaria
   * @param interactionId interacción solicitada
   * @return vacío: ningún identificador de muestra constituye evidencia real */
  public Optional<JsonNode> anonymizePreview(UUID courseId, UUID interactionId) {
    requireAvailableSource();
    return Optional.empty();
  }

  private void requireAvailableSource() {
    if (enabled) {
      throw CatalogCodes.unavailable(
          "La fuente real de interacciones requiere contexto de desafío persistido",
          "eligible-interactions", null);
    }
  }

  /** @param id interacción
   * @param preview resumen anonimizado
   * @param externalChallengeId desafío
   * @param statement enunciado real */
  public record EligibleInteractionSummary(
      UUID id, String preview, String externalChallengeId, String statement) { }
}
