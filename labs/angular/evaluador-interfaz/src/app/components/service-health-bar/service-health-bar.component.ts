import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ArcadeTone, GenericBadge } from '@2026-p4-fe/ui';
import { HealthCheck } from '../../models/evaluador.models';

/** Tono por estado de salud. */
const TONE: Record<HealthCheck['state'], ArcadeTone> = { checking: 'neutral', up: 'green', down: 'red' };

/** Barra con el estado de cada dependencia de la demo (llm-service, puente Kafka). */
@Component({
  selector: 'app-service-health-bar',
  standalone: true,
  imports: [GenericBadge],
  templateUrl: './service-health-bar.component.html',
  styleUrl: './service-health-bar.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ServiceHealthBarComponent {
  /** Dependencias a mostrar, en orden. */
  readonly checks = input<HealthCheck[]>([]);

  toneOf(check: HealthCheck): ArcadeTone {
    return TONE[check.state];
  }

  textOf(check: HealthCheck): string {
    if (check.state === 'checking') {
      return `verificando ${check.label}…`;
    }
    if (check.state === 'up') {
      return `${check.label} conectado`;
    }
    return `${check.label} no responde${check.detail ? ' (' + check.detail + ')' : ''}`;
  }
}
