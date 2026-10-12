import { ChangeDetectionStrategy, Component } from '@angular/core';
import { EvaluadorDashboardComponent } from './components/evaluador-dashboard/evaluador-dashboard.component';

/** Raíz de la demo del evaluador. */
@Component({
  selector: 'app-root',
  standalone: true,
  imports: [EvaluadorDashboardComponent],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppComponent {}
