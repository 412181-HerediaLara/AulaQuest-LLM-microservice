package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Autorización de la API admin del corpus de moderación (MOD-H09): servicio
 * confiable del Back Office, rol ADMIN en la identidad que propaga el Gateway
 * y el scope {@code llm.moderation-corpus.manage}. Sin identidad válida 401;
 * sin ADMIN 403; sin scope 401. A diferencia de la calibración institucional,
 * no acepta servicios que delegan el rol ADMIN: editar el corpus cambia qué
 * se bloquea, así que el rol tiene que venir en la identidad. */
@Component
public class ModerationCorpusAuthorization {

  /** Servicio confiable de la API administrativa. */
  private final String trustedService;
  /** Scope requerido para administrar el corpus. */
  private final String requiredScope;

  /** @param trustedServiceParam servicio confiable de la API administrativa
   * @param requiredScopeParam scope requerido para administrar el corpus */
  public ModerationCorpusAuthorization(
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.moderation-corpus-required-scope:"
          + "llm.moderation-corpus.manage}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Exige ADMIN y el scope del corpus.
   * @return la identidad delegada resuelta
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 o 403 según falte la identidad, el rol ADMIN o el scope */
  public CallerIdentity requireManager() {
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope);
  }

  /** Corpus and golden-set administration decided by the permission code: a person passes on
   * the code alone, the trusted service keeps the ADMIN and scope rule of {@link #requireManager()}.
   * @return the human actor or the delegated service identity
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 or 403 when the identity or the service scope is missing */
  public CallerIdentity requirePermittedManager() {
    return HumanPrincipalSupport.isHumanCaller()
        ? HumanPrincipalSupport.requireUser() : requireManager();
  }

  /** Read access to the policy routes: a human caller was already authorized by
   * the read-or-write permission check, so any gateway user passes; services
   * keep the ADMIN and scope rule of {@link #requireManager()}.
   * @return the human actor or the delegated service identity
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 or 403 when the identity or the service scope is missing */
  public CallerIdentity requireReader() {
    return HumanPrincipalSupport.isHumanCaller()
        ? HumanPrincipalSupport.requireUser() : requireManager();
  }

  /** Policy write routes: a human caller was already authorized by
   * {@code llm.policy.write}, so any gateway user passes; services keep the
   * ADMIN and scope rule of {@link #requireManager()}.
   * @return the human actor or the delegated service identity
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 or 403 when the identity or the service scope is missing */
  public CallerIdentity requirePermittedUserOrManager() {
    return requireReader();
  }
}
