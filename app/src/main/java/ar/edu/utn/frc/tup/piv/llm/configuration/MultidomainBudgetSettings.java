package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Activación independiente de Tutor; ningún flujo nuevo se habilita implícitamente.
 * @param flows recorridos explícitamente autorizados */
@ConfigurationProperties("llm.gateway.economy.multidomain")
public record MultidomainBudgetSettings(Set<Flow> flows) {
  /** Copia defensiva; ausencia de configuración significa desactivado. */
  public MultidomainBudgetSettings {
    flows = flows == null ? Set.of() : Set.copyOf(flows);
  }

  /** Recorridos que comparten el ledger individual existente. */
  public enum Flow {
    /** Asistencia conversacional RAG; su habilitación HTTP requiere coordinación. */
    RAG_CHAT,
    /** Mención autenticada al agente. */
    AGENT_MENTION
  }
}
