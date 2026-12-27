import { expect, test } from '@playwright/test';

/**
 * Capability status BFF + Operations readout (recl #41/#46/#65): the server gate is fail-closed
 * with no production E2E evidence, so every tracked capability must report disabled and the
 * console must render that status without fabricating health numbers.
 */

const MCP_TOKEN = process.env.E2E_MCP_TOKEN || 'e2e-test-token-012345678901234567890123456789';

test('capability status BFF reports fail-closed statuses', async ({ request }) => {
  const auth = { Authorization: `Bearer ${MCP_TOKEN}` };
  const response = await request.get('/api/v1/capabilities', { headers: auth });
  expect(response.status()).toBe(200);
  expect(response.headers()['cache-control']).toBe('no-store');
  const body: any = await response.json();
  const names: string[] = body.capabilities.map((capability: any) => capability.name);
  expect(names).toContain('authoritativeStorageV1');
  expect(names).toContain('searchIndexV1');
  expect(names).toContain('mutationV1');
  for (const capability of body.capabilities) {
    expect(capability.status).toBe('disabled');
    expect(capability.owner).toBeTruthy();
    expect(capability.provider).toBeTruthy();
    expect(capability.dependencyIssues.length).toBeGreaterThan(0);
  }

  const unauthenticated = await request.get('/api/v1/capabilities');
  expect(unauthenticated.status()).toBe(401);
  expect(unauthenticated.headers()['www-authenticate']).toBe('Bearer');

  const post = await request.post('/api/v1/capabilities', { headers: auth });
  expect(post.status()).toBe(405);
  expect(post.headers()['allow']).toBe('GET, HEAD');
});

test('console Operations panel shows the server-enforced capability status', async ({ page }) => {
  await page.addInitScript(
    ([token, expiresAt]) => {
      localStorage.setItem('recl.console.accessToken', token);
      localStorage.setItem('recl.console.expiresAtEpochMillis', expiresAt);
    },
    [MCP_TOKEN, String(Date.now() + 3_600_000)],
  );

  await page.goto('/console/operations');
  await expect(page.getByText('Capability status')).toBeVisible();
  await expect(page.getByText('searchIndexV1: disabled')).toBeVisible();
  await expect(page.getByText('authoritativeStorageV1: disabled')).toBeVisible();
  // Provider health/index/audit sections remain honestly Unsupported.
  await expect(page.getByText('Authoritative-store health')).toBeVisible();
  await expect(page.getByText('Unsupported').first()).toBeVisible();
});
