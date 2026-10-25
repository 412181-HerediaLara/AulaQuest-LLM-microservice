package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Production classification always crosses the AI Gateway. */
@Component
@Profile("prod")
public final class ModerationProductionGuard {
  /** @param viaGateway production routing */
  public ModerationProductionGuard(@Value("${llm.moderation.via-gateway:true}") boolean viaGateway) {
    if (!viaGateway) {
      throw new IllegalStateException("Production moderation requires the AI Gateway");
    }
  }
}
