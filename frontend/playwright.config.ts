import { defineConfig } from '@playwright/test';

// Phase 12: minimal browser smoke suite for the production deployment shape.
// It runs against a deployed stack (never the Vite dev server):
//   docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
//   npm run test:e2e
// E2E_BASE_URL defaults to the published frontend port of that stack.
export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:8080',
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { browserName: 'chromium' } }],
});
