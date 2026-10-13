import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericButton } from '@2026-p4-fe/ui';

/**
 * Barra superior de estado de la demo del generador.
 * Muestra el estado de salud del servicio (ping), el despliegue del modelo asignado y control de tema.
 */
@Component({
  selector: 'app-generator-health-bar',
  standalone: true,
  imports: [GenericBadge, GenericButton],
  templateUrl: './generator-health-bar.component.html',
  styleUrl: './generator-health-bar.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GeneratorHealthBarComponent {
  /** Indica si la conexión con llm-service está activa (ping 200). */
  readonly serviceConnected = input.required<boolean>();

  /** Indica si la función generator tiene un modelo asignado. */
  readonly modelAssigned = input.required<boolean>();

  /** Nombre del modelo asignado (por defecto 'fake-generator'). */
  readonly assignedModelName = input<string>('fake-generator');

  /** Tema visual actual ('light' | 'dark'). */
  readonly currentTheme = input<'light' | 'dark'>('dark');

  /** Emite al presionar el botón de alternar tema. */
  readonly toggleTheme = output<void>();

  /** Emite al solicitar verificación manual de salud. */
  readonly checkHealth = output<void>();

  readonly healthTone = computed<ArcadeTone>(() =>
    this.serviceConnected() ? 'green' : 'red',
  );

  readonly healthLabel = computed(() =>
    this.serviceConnected() ? 'llm-service conectado' : 'llm-service desconectado',
  );

  readonly assignmentTone = computed<ArcadeTone>(() =>
    this.modelAssigned() ? 'green' : 'gold',
  );

  readonly assignmentLabel = computed(() =>
    this.modelAssigned()
      ? `generator → ${this.assignedModelName()}`
      : 'modelo del generador sin verificar',
  );
}
