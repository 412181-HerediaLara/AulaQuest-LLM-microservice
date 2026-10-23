package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayLogicalInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;

/** Frontera financiera del Tutor, separada de la conversación pedagógica. */
final class TutorEconomicGate {
  /** Marcador privado: no es una respuesta pedagógica. */
  private static final String ECONOMIC_ERROR = "_economic_error";
  /** Modo fijo histórico. */
  private final GatewayLogicalInvocation logical;
  /** Modo prospectivo por consumo, o null en fixtures anteriores. */
  private final IndividualBudgetInvocation individual;
  /** Mismo registro idempotente y auditoría del Tutor. */
  private final TutorInteractionService.Bookkeeping bookkeeping;
  /** Etapas potenciales cotizadas antes del primer despacho. */
  private final List<ModelFunction> stages;
  /** Preferencia personal anticipada; M1 vuelve a validarla antes del despacho. */
  private final BooleanSupplier personalTutor;

  TutorEconomicGate(TutorInteractionService.Guards guards, TutorInteractionService.Bookkeeping bookkeepingParam,
      BooleanSupplier personalTutorParam) {
    logical = guards.logical();
    individual = guards.individual();
    bookkeeping = bookkeepingParam;
    personalTutor = personalTutorParam;
    var selected = new ArrayList<ModelFunction>();
    selected.add(ModelFunction.TUTOR);
    if (guards.classifier() != null && guards.classifier().isEnabled()) {
      selected.add(ModelFunction.MODERATOR);
    }
    if (guards.material() != null && guards.material().isEnabled()) {
      selected.add(ModelFunction.EMBEDDING);
    }
    stages = List.copyOf(selected);
  }

  void validateReplay(JsonNode replay) {
    var error = replay.get(ECONOMIC_ERROR);
    if (error != null) {
      throw new StudentBudgetRejected(StudentBudgetRejected.Code.valueOf(error.asText()), null);
    }
  }

  <T> T turn(Input input, Duration timeout, Supplier<T> body) {
    var attribution = AiCallScope.current();
    if (individual == null || !individual.enforces(attribution.courseCohortId())) {
      return body.get();
    }
    try {
      // No cotizar el TUTOR del sistema si primero se usará una key personal.
      // El ledger obtiene capacidad adicional atómicamente si M1 necesita fallback.
      var billableStages = personalTutor.getAsBoolean()
          ? stages.stream().filter(function -> function != ModelFunction.TUTOR).toList() : stages;
      return individual.invoke(LogicalInvocationRequest.tutor(input.actor(), attribution, input.key(), input.fingerprint()),
          timeout, billableStages, body);
    } catch (StudentBudgetRejected rejected) {
      var marker = bookkeeping.mapper().createObjectNode().put(ECONOMIC_ERROR, rejected.code().name());
      bookkeeping.audit().record(TutorInteractionService.OPERATION, "tutor-interaction", input.interactionId(),
          input.actor(), marker.toString());
      bookkeeping.idempotency().complete(TutorInteractionService.OPERATION, input.actor(), input.key(), input.interactionId(), marker);
      throw rejected;
    } catch (CodedException unavailableMembership) {
      bookkeeping.idempotency().release(TutorInteractionService.OPERATION, input.actor(), input.key());
      throw unavailableMembership;
    }
  }

  <T> T model(CallerIdentity actor, UUID key, String fingerprint, Duration timeout, Supplier<T> body) {
    if (individual != null && individual.configured() || logical == null || !logical.enabled(ModelFunction.TUTOR)) {
      return body.get();
    }
    return logical.invoke(LogicalInvocationRequest.tutor(actor, AiCallScope.current(), key, fingerprint), timeout, body);
  }

  /** @param actor identidad autenticada
   * @param key clave estable
   * @param fingerprint contenido del pedido
   * @param interactionId identidad de la interacción */
  record Input(CallerIdentity actor, UUID key, String fingerprint, UUID interactionId) { }

  /** @param logical modo fijo histórico
   * @param individual modo por consumo */
  record Finance(GatewayLogicalInvocation logical, IndividualBudgetInvocation individual) { }
}
