package ar.edu.utn.frc.tup.piv.llm.application.service.platform;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Presupuesto de IA de la plataforma para lo que arma el admin. Apagado por
 * defecto: sin habilitarlo, los pedidos con IA del admin responden 403. */
@Component
@ConfigurationProperties(prefix = "llm.platform-ai")
public class PlatformAiProperties {
  /** Pedidos con IA por mes, por defecto. */
  private static final int DEFAULT_MONTHLY_JOB_LIMIT = 50;

  /** Si la plataforma puede gastar IA. */
  private boolean enabled;
  /** Pedidos con IA del admin por mes calendario. */
  private int monthlyJobLimit = DEFAULT_MONTHLY_JOB_LIMIT;

  /** Valores por defecto: apagado y con el tope mensual por defecto. */
  public PlatformAiProperties() {
    this.enabled = false;
  }

  /** @return si la plataforma puede gastar IA */
  public boolean isEnabled() {
    return enabled;
  }

  /** @param value si la plataforma puede gastar IA */
  public void setEnabled(boolean value) {
    this.enabled = value;
  }

  /** @return pedidos con IA por mes */
  public int getMonthlyJobLimit() {
    return monthlyJobLimit;
  }

  /** @param value pedidos con IA por mes */
  public void setMonthlyJobLimit(int value) {
    this.monthlyJobLimit = value;
  }
}
