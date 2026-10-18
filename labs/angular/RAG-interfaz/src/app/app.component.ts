import { ChangeDetectionStrategy, Component } from '@angular/core';
import { GenericToast } from '@2026-p4-fe/ui';
import { RagDashboardComponent } from './components/rag-dashboard/rag-dashboard.component';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RagDashboardComponent, GenericToast],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppComponent {}
