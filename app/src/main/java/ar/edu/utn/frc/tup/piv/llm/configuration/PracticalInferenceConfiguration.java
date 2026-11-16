package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.inference.PracticalInferenceLimits;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference.InferenceRetention;
import ar.edu.utn.frc.tup.piv.llm.application.inference.AcceptInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.CancelInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExecuteInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExpireHeldInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferencePorts;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceService;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ProviderRetryWindow;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ReconcileInference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Casos de uso de la inferencia para Desafíos Prácticos y sus plazos. Todo
 * existe solo con {@code llm.inference.practical.enabled=true}. */
@Configuration
@PracticalInferenceEnabled
public class PracticalInferenceConfiguration {

  /** @param output conservación de la salida desde el estado terminal
   * @param correctionWindow plazo hasta la corrección definitiva (Practical)
   * @param idempotency conservación de la marca de idempotencia
   * @param dispatchLease plazo de un despacho antes de reconciliarlo
   * @return los plazos de la tabla de operaciones */
  @Bean
  InferenceRetention inferenceRetention(
      @Value("${llm.inference.practical.retention.output:P30D}") Duration output,
      @Value("${llm.inference.practical.retention.correction-window:P0D}") Duration correctionWindow,
      @Value("${llm.inference.practical.retention.idempotency:P365D}") Duration idempotency,
      @Value("${llm.inference.practical.dispatch-lease:PT5M}") Duration dispatchLease) {
    return new InferenceRetention(output.plus(correctionWindow), idempotency, dispatchLease);
  }

  /** @param providerCap tope de salida que se le pide al proveedor
   * @param maxTimeout tope del tiempo de ejecución
   * @return las cotas de la llamada */
  @Bean
  PracticalInferenceLimits practicalInferenceLimits(
      @Value("${llm.evaluation.max-output-tokens:2048}") int providerCap,
      @Value("${llm.inference.practical.max-timeout:PT60S}") Duration maxTimeout) {
    return new PracticalInferenceLimits(providerCap, maxTimeout);
  }

  /** @param operations operaciones guardadas
   * @param modes modo de IA del curso
   * @param budget bolsa del práctico
   * @param mapper lector JSON
   * @param model modelo del evaluador de prácticos
   * @return aceptación de pedidos */
  @Bean
  AcceptInference acceptInference(InferenceOperationRepository operations, CourseAiModePort modes,
      InferenceBudgetPort budget, ObjectMapper mapper, InferenceModelPort model) {
    return new AcceptInference(operations, modes, budget, mapper, model);
  }

  /** @param operations operaciones guardadas
   * @param modes modo de IA del curso
   * @param budget bolsa del práctico
   * @param model modelo del evaluador de prácticos
   * @return los puertos de la ejecución */
  @Bean
  InferencePorts inferencePorts(InferenceOperationRepository operations, CourseAiModePort modes,
      InferenceBudgetPort budget, InferenceModelPort model) {
    return new InferencePorts(operations, modes, budget, model);
  }

  /** @param providerRetryWindow cuánto se espera al proveedor antes de fallar
   * @return la ventana de reintento, medida con el reloj del sistema */
  @Bean
  ProviderRetryWindow providerRetryWindow(
      @Value("${llm.inference.practical.provider-retry-window:PT25M}") Duration providerRetryWindow) {
    return new ProviderRetryWindow(providerRetryWindow, Clock.systemUTC());
  }

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON
   * @param retryWindow cuánto se espera al proveedor antes de fallar
   * @return ejecución de operaciones aceptadas */
  @Bean
  ExecuteInference executeInference(InferencePorts ports, ObjectMapper mapper, ProviderRetryWindow retryWindow) {
    return new ExecuteInference(ports, mapper, retryWindow);
  }

  /** @param operations operaciones guardadas
   * @param budget bolsa del práctico
   * @return vencimiento de la retención de política */
  @Bean
  ExpireHeldInference expireHeldInference(InferenceOperationRepository operations, InferenceBudgetPort budget) {
    return new ExpireHeldInference(operations, budget, Clock.systemUTC());
  }

  /** @param operations operaciones guardadas
   * @param model modelo del evaluador de prácticos
   * @param budget bolsa del práctico
   * @param mapper lector JSON
   * @return reconciliación de lo incierto */
  @Bean
  ReconcileInference reconcileInference(InferenceOperationRepository operations, InferenceModelPort model,
      InferenceBudgetPort budget, ObjectMapper mapper) {
    return new ReconcileInference(operations, model, budget, mapper);
  }

  /** @param accept aceptación
   * @param cancel cancelación y consulta
   * @param operations operaciones guardadas
   * @param model modelo del evaluador de prácticos
   * @return los casos de uso del endpoint */
  @Bean
  PracticalInferenceService practicalInferenceService(AcceptInference accept, CancelInference cancel,
      InferenceOperationRepository operations, InferenceModelPort model) {
    return new PracticalInferenceService(accept, cancel, operations, model);
  }

  /** @param operations operaciones guardadas
   * @param budget bolsa del práctico
   * @return cancelación y consulta */
  @Bean
  CancelInference cancelInference(InferenceOperationRepository operations, InferenceBudgetPort budget) {
    return new CancelInference(operations, budget);
  }
}
