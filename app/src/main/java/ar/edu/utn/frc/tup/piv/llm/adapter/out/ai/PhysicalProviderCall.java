package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.util.UUID;
import java.util.function.Supplier;

/** Observa el adapter ya seleccionado y validado.
 * No resuelve secretos ni elige modelos. */
final class PhysicalProviderCall {
  private PhysicalProviderCall() { }

  static ProviderReply chat(UUID deploymentId, Credential credential, String model, String prompt,
      Supplier<ProviderReply> call) {
    var session = prepare(deploymentId, credential, model);
    var result = invoke(session, call);
    if (session != null) {
      session.reply(result, GatewayUsageLog.estimateTokens(prompt));
    }
    return result;
  }

  static ProviderEmbeddings embed(UUID deploymentId, Credential credential, String model, int estimatedInput,
      Supplier<ProviderEmbeddings> call) {
    var session = prepare(deploymentId, credential, model);
    var result = invoke(session, call);
    if (session != null) {
      session.embeddings(result.inputTokens(), estimatedInput);
    }
    return result;
  }

  private static GatewayPhysicalAccounting.Session prepare(UUID deploymentId, Credential credential, String model) {
    var session = GatewayPhysicalScope.currentAttempt();
    if (session != null) {
      // Una key de docente ("Mis keys") no tiene curso y no es global.
      var attribution = new EconomicLedgerPort.CredentialAttribution(credential.id(), credential.scopeName());
      session.prepare(new EconomicLedgerPort.Target(credential.providerKey(), model, deploymentId, attribution));
    }
    return session;
  }

  private static PhysicalEvidence.Outcome outcome(RuntimeException failure) {
    return failure instanceof ProviderException provider && provider.metadata().httpStatus() != null
        ? PhysicalEvidence.Outcome.FAILED : PhysicalEvidence.Outcome.UNKNOWN;
  }

  private static <T> T invoke(GatewayPhysicalAccounting.Session session, Supplier<T> call) {
    try {
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope.mark(
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope.Stage.ENTERED);
      return call.get();
    } catch (RuntimeException failure) {
      if (session != null) {
        session.failure(outcome(failure));
      }
      throw failure;
    }
  }
}
