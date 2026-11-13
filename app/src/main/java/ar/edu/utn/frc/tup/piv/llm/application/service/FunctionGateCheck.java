package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;

/** Aplica la compuerta por función a las llamadas de modelo con el contexto de
 * la llamada en curso (organización, curso y dominio). Sin compuerta
 * configurada no rechaza nada. */
final class FunctionGateCheck {
  /** Sin compuerta: toda llamada pasa. */
  static final FunctionGateCheck NONE = new FunctionGateCheck(null);

  /** Compuerta por función, o {@code null}. */
  private final FunctionGate gate;

  /** @param gateParam compuerta por función, o {@code null} si no hay */
  FunctionGateCheck(FunctionGate gateParam) {
    this.gate = gateParam;
  }

  /** @param function función de la llamada
   * @param systemKeyOnly si la llamada exige la key del sistema
   * @return si la función del curso solo admite la key del docente */
  boolean teacherOnly(ModelFunction function, boolean systemKeyOnly) {
    if (gate == null || !function.tutorProfile() || systemKeyOnly
        || AiCallScope.current().domain() == AiCallDomain.ASSISTANT) {
      return false;
    }
    return gate.inspect(request(function, FunctionGate.Source.SYSTEM)).reason()
        == FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY;
  }

  /** @param function función de la llamada
   * @param source de qué key sale la llamada
   * @throws FunctionGateException si la compuerta la rechaza */
  void require(ModelFunction function, FunctionGate.Source source) {
    if (gate != null && function.tutorProfile()) {
      gate.require(request(function, source));
    }
  }

  /** @param teacherOnly si la función solo admite la key del docente
   * @param function función de la llamada
   * @param source de qué key sale la llamada si no es solo del docente
   * @throws FunctionGateException si la compuerta la rechaza */
  void require(boolean teacherOnly, ModelFunction function, FunctionGate.Source source) {
    require(function, teacherOnly ? FunctionGate.Source.TEACHER : source);
  }

  /** @param function función cuya key del docente no está disponible
   * @return el rechazo de la función que solo admite la key del docente */
  static FunctionGateException teacherKeyOnly(ModelFunction function) {
    return FunctionGateException.teacherKeyOnly(function.name().toLowerCase(Locale.ROOT));
  }

  private FunctionGate.Request request(ModelFunction function, FunctionGate.Source source) {
    return new FunctionGate.Request(function, OrganizationScopeContext.current().orElse(null),
        AiCallScope.current().courseCohortId(), AiCallScope.current().domain(), source);
  }
}
