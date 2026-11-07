package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Sesión de ayuda multi-turno de un usuario dentro de una organización.
// organizationId es obligatorio y nunca tiene default. lastFeatureNumber es
// la última funcionalidad respondida (null al inicio), para las repreguntas;
// pendingOptions y pendingContinuation: lo ofrecido y el resto de una
// respuesta larga.
public record HelpChatSession(
    UUID id,
    UUID organizationId,
    UUID userId,
    HelpAudience audience,
    Instant createdAt,
    Instant lastActivityAt,
    Instant expiresAt,
    String lastFeatureNumber,
    String pendingOptions,
    String pendingContinuation) {

  /**
   * Valida invariantes defensivas de la sesión de chat.
   */
  public HelpChatSession {
    Objects.requireNonNull(organizationId, "organizationId es obligatorio y no puede ser nulo");
    Objects.requireNonNull(userId, "userId es obligatorio");
    Objects.requireNonNull(audience, "audience es obligatoria");
    Objects.requireNonNull(expiresAt, "expiresAt es obligatorio");
  }

  /**
   * Determina si la sesión ha expirado respecto a un instante dado.
   *
   * @param now instante de referencia
   * @return true si la sesión ha vencido
   */
  public boolean isExpired(Instant now) {
    return now.isAfter(expiresAt);
  }

  /**
   * Extiende la expiración y actualiza la actividad de la sesión.
   *
   * @param activityTime instante de actividad actual
   * @param newExpiry nuevo instante de vencimiento
   * @return sesión actualizada
   */
  public HelpChatSession touch(Instant activityTime, Instant newExpiry) {
    return new HelpChatSession(
        id,
        organizationId,
        userId,
        audience,
        createdAt,
        activityTime,
        newExpiry,
        lastFeatureNumber,
        pendingOptions,
        pendingContinuation);
  }
}
