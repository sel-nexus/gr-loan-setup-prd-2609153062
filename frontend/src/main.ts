/** Bootstrap the NgModule application and report only a fixed startup failure message. */
import { platformBrowserDynamic } from '@angular/platform-browser-dynamic';
import { AppModule } from './app/app.module';
platformBrowserDynamic().bootstrapModule(AppModule).catch(() => console.error('Unable to start the portal.'));
