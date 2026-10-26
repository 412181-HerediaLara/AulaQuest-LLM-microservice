import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideZonelessChangeDetection } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { AppComponent } from './app/app.component';
import { tracingInterceptor } from './app/core/tracing.interceptor';

bootstrapApplication(AppComponent, {providers: [provideZonelessChangeDetection(), provideHttpClient(withInterceptors([tracingInterceptor]))]}).catch(error => console.error(error));
