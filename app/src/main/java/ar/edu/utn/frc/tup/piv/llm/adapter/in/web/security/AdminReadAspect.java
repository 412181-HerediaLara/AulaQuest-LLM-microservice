package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.stereotype.Component;

/** Enforces {@link RequireReadOrWrite} before the endpoint runs. */
@Aspect
@Component
public class AdminReadAspect {
  /** Any-of guard. */
  private final AdminReadAuthorization authorization;

  /** @param authorizationParam any-of guard */
  public AdminReadAspect(AdminReadAuthorization authorizationParam) {
    this.authorization = authorizationParam;
  }

  /** @param required annotation found on the intercepted method */
  @Before("@annotation(required)")
  public void check(RequireReadOrWrite required) {
    authorization.requireReadOrWrite(required.value());
  }
}
