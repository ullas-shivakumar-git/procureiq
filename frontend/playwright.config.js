import { defineConfig, devices } from '@playwright/test'

// UI tests against a running ProcureIQ (the jar serves the built UI on :8080).
//   npm run build && (cd ../backend && ./mvnw spring-boot:run)   then   npm run e2e
// The policy-search tests skip themselves unless the app runs in the postgres profile.
export default defineConfig({
  testDir: './e2e',
  timeout: 60_000, // a CPU-only local LLM can take ~10 s per preview
  expect: { timeout: 30_000 },
  fullyParallel: false, // the tests share one app and its data
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://localhost:8080',
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
})
