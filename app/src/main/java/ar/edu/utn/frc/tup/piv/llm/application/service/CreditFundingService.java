package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingAdministrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Authorized financing use cases reuse the existing atomic persistence commands. */
@Service
public class CreditFundingService {
  /** Independent institutional contributions. */
  private final FundingAdministrationPort administration;
  /** Requests, cancellation and explicit limits. */
  private final FundingRequestPort requests;
  /** Economic approval. */
  private final FundingApprovalPort approvals;
  /** Durable restrictions and replacement. */
  private final FundingBackingPort backing;
  /** Metadata ownership, without resolving secrets. */
  private final ProviderCredentialPort credentials;

  /** @param administrationParam independent institutional commands
   * @param requestsParam requests and policies
   * @param approvalsParam economic approval
   * @param backingParam backing transitions
   * @param credentialsParam owned credential metadata */
  public CreditFundingService(FundingAdministrationPort administrationParam, FundingRequestPort requestsParam,
      FundingApprovalPort approvalsParam, FundingBackingPort backingParam, ProviderCredentialPort credentialsParam) {
    administration = administrationParam;
    requests = requestsParam;
    approvals = approvalsParam;
    backing = backingParam;
    credentials = credentialsParam;
  }

  /** @param command institutional contribution
   * @return durable command */
  public UUID contribute(FundingAdministrationPort.Contribution command) {
    return administration.fixContribution(command);
  }

  /** @param context authorized owner
   * @param credential personal credential
   * @param amount exact internal financing requested
   * @return pending source */
  public UUID request(FundingRequestPort.Context context, UUID credential, BigDecimal amount) {
    credentials.get(credential).filter(value -> context.actor().equals(value.ownerUserId())
        && "USER".equals(value.scopeName()))
        .orElseThrow(() -> new java.util.NoSuchElementException("Unknown personal credential"));
    return requests.requestOwned(context, credential, amount);
  }

  /** @param command authorized economic decision
   * @return durable command */
  public UUID decide(FundingApprovalPort.Decision command) {
    return approvals.decide(command);
  }

  /** @param command owner cancellation, enforced again by persistence
   * @return cancelled source */
  public UUID cancel(FundingRequestPort.Cancellation command) {
    return requests.cancel(command);
  }

  /** @param command authorized limit
   * @return policy identity */
  public UUID limit(FundingRequestPort.LimitChange command) {
    return requests.configureLimit(command);
  }

  /** @param command authorized backing transition
   * @return durable command */
  public UUID changeBacking(FundingBackingPort.Change command) {
    return backing.change(command);
  }

  /** @param command authorized institutional replacement
   * @return durable command */
  public UUID substitute(FundingBackingPort.Substitution command) {
    return backing.substitute(command);
  }
}
