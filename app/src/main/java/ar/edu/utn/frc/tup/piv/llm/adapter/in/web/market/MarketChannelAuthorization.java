package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Caller;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.ServiceOrganizationAssertion;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Fail-closed technical authorization of the B8 channel (PROPUESTO).
 * No scope name is invented: approved services and authorities come
 * from configuration agreed with Identity/Gateway; empty denies all.
 * Humans, delegated users and the workbench bypass are rejected. */
@Component
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public class MarketChannelAuthorization {
  /** Gateway principal type of a technical caller. */
  private static final String SERVICE = "service";
  /** Approved technical identities; empty denies all. */
  private final Set<String> services;
  /** Authority for reserve, query, deliver and cancel; blank denies. */
  private final String purchaseAuthority;
  /** Authority for linking and closing pools; blank denies all. */
  private final String poolAuthority;
  /** Authority to relay a teacher's replenishment; blank denies all. */
  private final String replenishAuthority;

  /** Channel without the replenishment capability, as before it existed.
   * @param servicesParam comma-separated approved service identities
   * @param purchaseParam agreed purchase authority
   * @param poolParam agreed pool administration authority */
  public MarketChannelAuthorization(String servicesParam, String purchaseParam, String poolParam) {
    this(servicesParam, purchaseParam, poolParam, "");
  }

  /** @param servicesParam comma-separated approved service identities
   * @param purchaseParam agreed purchase authority
   * @param poolParam agreed pool administration authority
   * @param replenishParam authority to relay a replenishment, no default */
  @Autowired
  public MarketChannelAuthorization(@Value("${llm.credits.market.allowed-services:}") String servicesParam,
      @Value("${llm.credits.market.purchase-authority:}") String purchaseParam,
      @Value("${llm.credits.market.pool-authority:}") String poolParam,
      @Value("${llm.credits.market.replenish-authority:}") String replenishParam) {
    services = Arrays.stream(servicesParam.split(",")).map(String::trim).filter(value -> !value.isEmpty())
        .collect(Collectors.toUnmodifiableSet());
    purchaseAuthority = purchaseParam.trim();
    poolAuthority = poolParam.trim();
    replenishAuthority = replenishParam.trim();
  }

  /** Capability groups proposed to Mercado; authority names pending. */
  public enum Capability {
    /** Reserve, query orders, deliver and cancel. */
    PURCHASE,
    /** Link, query and close pools. */
    POOL,
    /** Relay a teacher's replenishment; commits capacity, so not POOL. */
    REPLENISH
  }

  /** @param request current request
   * @param capability operation group
   * @param organization declared organization; must equal the signed one
   * @return verified technical caller
   * @throws MarketChannelException if not approved, absent or different */
  public Caller require(HttpServletRequest request, Capability capability, UUID organization) {
    // Identity first: an unapproved caller learns nothing about the body.
    Caller caller = require(request, capability);
    if (organization == null) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    if (!caller.organization().equals(organization)) {
      throw new MarketChannelException(Code.CONTEXT_MISMATCH);
    }
    return caller;
  }

  /** @param request current request
   * @param capability operation group
   * @return verified technical caller, bound to the signed organization
   * @throws MarketChannelException if any identity element is not approved */
  public Caller require(HttpServletRequest request, Capability capability) {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    String authority = switch (capability) {
      case PURCHASE -> purchaseAuthority;
      case POOL -> poolAuthority;
      case REPLENISH -> replenishAuthority;
    };
    if (authentication == null || !authentication.isAuthenticated() || authority.isEmpty()
        || !SERVICE.equals(request.getHeader(IdentityHeaders.PRINCIPAL_TYPE))
        || request.getHeader(IdentityHeaders.DELEGATED_USER) != null
        || !services.contains(authentication.getName())
        || authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).noneMatch(authority::equals)) {
      throw new MarketChannelException(Code.CALLER_NOT_AUTHORIZED);
    }
    UUID signed = ServiceOrganizationAssertion.of(request)
        .orElseThrow(() -> new MarketChannelException(Code.CALLER_NOT_AUTHORIZED));
    String requestId = request.getHeader(IdentityHeaders.REQUEST_ID);
    String traceparent = request.getHeader(IdentityHeaders.TRACEPARENT);
    if (!TraceContext.isValidRequestId(requestId) || !TraceContext.isValidTraceparent(traceparent)) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    return new Caller(authentication.getName(), signed, requestId, traceparent);
  }
}
