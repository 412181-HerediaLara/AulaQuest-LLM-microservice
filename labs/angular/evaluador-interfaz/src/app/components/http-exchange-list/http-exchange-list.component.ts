import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { HttpExchange, IdentityProfile } from '../../models/evaluador.models';

/** Identidad que inyecta el Gateway simulado de la demo según el prefijo. */
const IDENTITY: Record<IdentityProfile, string> = {
  service: 'Servicio de desafíos prácticos (Tema 05) · X-Service-Scopes: llm.tutor.interact',
  admin: 'admin-service · X-User-Roles: ADMIN · X-Delegated-User: docente 1111…',
  kafka: 'Tema 05 simulado (puente Kafka) · headers del mensaje: traceparent, X-Request-Id',
};

/**
 * Lista desplegable de los pedidos HTTP de una operación con su respuesta. Solo muestra lo que
 * recibe: quien arma los {@link HttpExchange} es responsable de no incluir secretos.
 */
@Component({
  selector: 'app-http-exchange-list',
  standalone: true,
  templateUrl: './http-exchange-list.component.html',
  styleUrl: './http-exchange-list.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HttpExchangeListComponent {
  /** Pedidos en el orden en que se hicieron. */
  readonly calls = input<HttpExchange[]>([]);

  identityOf(call: HttpExchange): string {
    return IDENTITY[call.profile];
  }

  render(call: HttpExchange): string {
    const request = call.requestBody !== undefined ? '→ body ' + pretty(call.requestBody) : '→ sin cuerpo';
    const response = call.body === null || call.body === undefined ? '' : pretty(call.body);
    return `${request}\n\n← ${call.status || 'sin respuesta'} (${call.ms} ms)\n${response}`;
  }
}

function pretty(value: unknown): string {
  return typeof value === 'string' ? value : JSON.stringify(value, null, 2);
}
