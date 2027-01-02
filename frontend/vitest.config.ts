import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react() as never],
  test: {
    environment: 'jsdom',
    // vmThreads creates one jsdom environment per worker and reuses it across
    // test files (still isolating module state per file), instead of creating
    // a fresh jsdom per file — that dominated full-suite runtime.
    pool: 'vmThreads',
    globals: true,
    setupFiles: './src/test/setup.ts',
    // Phase 12: Playwright specs under e2e/ are run by `npm run test:e2e`, not Vitest.
    exclude: ['**/node_modules/**', '**/dist/**', 'e2e/**'],
  },
});

