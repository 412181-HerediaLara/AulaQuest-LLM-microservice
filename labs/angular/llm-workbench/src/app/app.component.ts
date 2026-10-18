import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterOutlet } from '@angular/router';

/**
 * Componente raíz de la aplicación.
 *
 * Toda la navegación y el chrome visual viven en `WorkbenchShellComponent`;
 * aquí sólo se monta el `<router-outlet>` para evitar cabeceras duplicadas.
 */
@Component({
  selector: 'wb-root',
  standalone: true,
  imports: [RouterOutlet],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AppComponent {
  readonly title = 'Workbench LLM · Calibración & Evaluación';
}
