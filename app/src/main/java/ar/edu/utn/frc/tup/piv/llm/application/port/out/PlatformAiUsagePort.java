package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** Uso de IA de la plataforma en el mes en curso. */
public interface PlatformAiUsagePort {
  /** @return pedidos con IA del admin creados este mes */
  int jobsThisMonth();
}
