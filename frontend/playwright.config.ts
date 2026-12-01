/** Configure later live journeys with full Chromium; run this runner under Node twenty-four. */
import { defineConfig } from '@playwright/test';
export default defineConfig({ testDir: './e2e', fullyParallel: false, timeout: 30000, use: { baseURL: process.env['E2E_BASE_URL'] || 'http://localhost:4200', channel: 'chromium', viewport: { width: 1440, height: 1000 }, trace: 'retain-on-failure' }, reporter: [['list']] });
