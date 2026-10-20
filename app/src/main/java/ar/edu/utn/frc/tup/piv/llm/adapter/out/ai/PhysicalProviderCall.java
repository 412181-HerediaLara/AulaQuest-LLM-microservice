package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.util.UUID;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/** Observa el adapter ya seleccionado y validado.
 * No resuelve secretos ni elige modelos. */
final class PhysicalProviderCall {
  /** Cota conservadora de framing del payload de un mensaje, solo para BYTE_BPE certificado. */
  private static final int CHAT_FRAMING_BOUND = 128;

  private PhysicalProviderCall() { }

  static ProviderReply chat(UUID deploymentId, Credential credential, String model, String prompt,
      Integer maxOutputTokens, Supplier<ProviderReply> call) {
    var bounds = chatBounds(credential, prompt, maxOutputTokens);
    var session = prepare(deploymentId, credential, model, bounds);
    var result = invoke(session, call);
    if (session != null) {
      session.reply(result, GatewayUsageLog.estimateTokens(prompt));
    }
    return result;
  }

  private static ProviderCostQuotes.DispatchBounds chatBounds(Credential credential, String prompt, Integer maximumOutput) {
    var cost = ProviderCostScope.current();
    if (cost == null) {
      return null;
    }
    if (maximumOutput == null) {
      var failure = new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
      cost.reject(failure);
      throw failure;
    }
    return new ProviderCostQuotes.DispatchBounds((long) prompt.getBytes(StandardCharsets.UTF_8).length + CHAT_FRAMING_BOUND,
        maximumOutput, ProviderCostQuotes.configurationFingerprint(credential.configuration()));
  }

  static ProviderEmbeddings embed(UUID deploymentId, Credential credential, String model, List<String> texts, int estimatedInput,
      Supplier<ProviderEmbeddings> call) {
    var bounds = ProviderCostScope.current() == null ? null : new ProviderCostQuotes.DispatchBounds(
        texts.stream().mapToLong(text -> (long) text.getBytes(StandardCharsets.UTF_8).length + CHAT_FRAMING_BOUND).sum(),
        0, ProviderCostQuotes.configurationFingerprint(credential.configuration()));
    var session = prepare(deploymentId, credential, model, bounds);
    var result = invoke(session, call);
    if (session != null) {
      session.embeddings(result.inputTokens(), estimatedInput);
    }
    return result;
  }

  private static GatewayPhysicalAccounting.Session prepare(UUID deploymentId, Credential credential, String model,
      ProviderCostQuotes.DispatchBounds bounds) {
    var session = GatewayPhysicalScope.currentAttempt();
    if (session != null) {
      // Una key de docente ("Mis keys") no tiene curso y no es global.
      var attribution = new EconomicLedgerPort.CredentialAttribution(credential.id(), credential.scopeName());
      session.prepare(new EconomicLedgerPort.Target(credential.providerKey(), model, deploymentId, attribution), bounds);
    }
    return session;
  }

  private static PhysicalEvidence.Outcome outcome(RuntimeException failure) {
    return failure instanceof ProviderException provider && provider.metadata().httpStatus() != null
        ? PhysicalEvidence.Outcome.FAILED : PhysicalEvidence.Outcome.UNKNOWN;
  }

  private static <T> T invoke(GatewayPhysicalAccounting.Session session, Supplier<T> call) {
    try {
      ProviderDispatchScope.mark(
          ProviderDispatchScope.Stage.ENTERED);
      return call.get();
    } catch (RuntimeException failure) {
      if (session != null) {
        session.failure(outcome(failure));
      }
      throw failure;
    }
  }
}
