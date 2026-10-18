import { ChangeDetectionStrategy, Component } from '@angular/core';
import { GenericToast } from '@2026-p4-fe/ui';
import { GeneratorDashboardComponent } from './components/generator-dashboard/generator-dashboard.component';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [GeneratorDashboardComponent, GenericToast],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppComponent {}
