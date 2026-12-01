import { Page } from '@playwright/test';

type NegativeResponse = { path: string; method: string; status: 404 | 422 };
type ErrorCapture = (() => string[]) & { expectResponse(response: NegativeResponse): void };

/** Capture failures; exempt only exact resource errors backed by known negative responses. */
export function captureConsoleErrors(page: Page, initiallyAnonymous = true): ErrorCapture {
  const failures: string[] = [];
  const consoleErrors: { text: string; url: string }[] = [];
  const expected: { url: string; status: number }[] = [];
  const armed: NegativeResponse[] = [];
  let anonymous = initiallyAnonymous;
  page.on('pageerror', error => failures.push(error.message));
  page.on('response', response => {
    const path = new URL(response.url()).pathname;
    const method = response.request().method();
    const status = response.status();
    if (path === '/api/auth/login' && method === 'POST' && status === 200) anonymous = false;
    if (path === '/api/auth/logout' && method === 'POST' && status === 200) anonymous = true;
    if (anonymous && path === '/api/auth/me' && method === 'GET' && status === 401) {
      expected.push({ url: response.url(), status });
    } else {
      const index = armed.findIndex(value => value.path === path && value.method === method && value.status === status);
      if (index >= 0) {
        armed.splice(index, 1);
        expected.push({ url: response.url(), status });
      }
    }
  });
  page.on('console', message => {
    if (message.type() === 'error') consoleErrors.push({ text: message.text(), url: message.location().url });
  });
  const errors = (() => {
    const remaining = [...expected];
    const messages: Record<number, string> = {
      401: 'Failed to load resource: the server responded with a status of 401 (Unauthorized)',
      404: 'Failed to load resource: the server responded with a status of 404 (Not Found)',
      422: 'Failed to load resource: the server responded with a status of 422 (Unprocessable Entity)'
    };
    return [...failures, ...consoleErrors.filter(error => {
      const index = remaining.findIndex(response => response.url === error.url && (messages[response.status] === error.text || error.text === `Failed to load resource: the server responded with a status of ${response.status} ()`));
      if (index < 0) return true;
      remaining.splice(index, 1);
      return false;
    }).map(error => `${error.url}: ${error.text}`)];
  }) as ErrorCapture;
  errors.expectResponse = response => armed.push(response);
  return errors;
}
