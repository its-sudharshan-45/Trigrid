import { expect, test } from '@playwright/test';

// Phase 12 smoke coverage: proves the production images serve the SPA, the SPA
// reaches the API cross-origin, registration/login work end to end, and the
// authenticated shell + workflows route render. Provider-dependent flows
// (Google/Slack/GitHub OAuth, real LLM calls) are covered by the manual matrix
// in docs/PHASE12_IMPLEMENTATION.md — they need owner credentials and are never
// faked here.
test('register, sign in, and reach the dashboard and workflows pages', async ({ page }) => {
  const stamp = Date.now();
  const email = `e2e-${stamp}@example.com`;
  const password = 'SmokeTest123!';

  await page.goto('/register');
  await expect(page.getByRole('heading', { name: 'Create your Trigrid account' })).toBeVisible();
  await page.getByPlaceholder('Asha Kumar').fill('Smoke Tester');
  await page.getByPlaceholder('you@example.com').fill(email);
  await page.getByPlaceholder('Create a strong password').fill(password);
  await page.getByPlaceholder('Re-enter your password').fill(password);
  await page.getByRole('button', { name: 'Create account' }).click();

  await page.waitForURL('**/login');
  await page.getByPlaceholder('you@example.com').fill(email);
  await page.getByPlaceholder('Enter your password').fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();

  await page.waitForURL('**/dashboard');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();

  // Navigate via the in-app link, not page.goto: access tokens live in memory
  // only (by design), so a full page load would end the session at /login.
  await page.getByRole('link', { name: 'Workflows' }).first().click();
  await page.waitForURL('**/workflows');
  await expect(page.locator('h1', { hasText: 'Workflows' }).first()).toBeVisible();
});
