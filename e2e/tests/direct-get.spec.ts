import { randomBytes } from 'node:crypto';
import { expect, test, type APIRequestContext } from '@playwright/test';

/**
 * Direct Get integration E2E (recl #41/#24/#107): the app runs with token-mode MCP auth and
 * ephemeral memory storage (see the CI e2e job). These tests exercise the real path
 * MCP save_context -> POST /mcp -> GET /api/v1/contexts/{id} (ContextApiHandler) -> console
 * Contexts panel, with no mocks and no client-side data fabrication.
 */

const MCP_TOKEN = process.env.E2E_MCP_TOKEN || 'e2e-test-token-012345678901234567890123456789';

/** RFC 9562 UUIDv7 (canonical lowercase) for contextId / requestId. */
function uuidv7(): string {
  const ms = Date.now().toString(16).padStart(12, '0');
  const random = randomBytes(11).toString('hex');
  const variant = '89ab'[parseInt(random[6], 16) % 4];
  return `${ms.slice(0, 8)}-${ms.slice(8, 12)}-7${random.slice(0, 3)}-${variant}${random.slice(7, 10)}-${random.slice(10, 22)}`;
}

async function callTool(
  request: APIRequestContext,
  name: string,
  args: Record<string, unknown>,
): Promise<{ isError: boolean; payload: Record<string, any> }> {
  const response = await request.post('/mcp', {
    headers: {
      Authorization: `Bearer ${MCP_TOKEN}`,
      'Content-Type': 'application/json',
      Accept: 'application/json, text/event-stream',
    },
    data: { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } },
  });
  expect(response.status(), await response.text()).toBe(200);
  const body: any = await response.json();
  expect(body.error).toBeUndefined();
  const result = body.result;
  expect(result.content?.[0]?.type).toBe('text');
  return { isError: !!result.isError, payload: JSON.parse(result.content[0].text) };
}

async function saveContext(request: APIRequestContext, title: string): Promise<string> {
  const contextId = uuidv7();
  const saved = await callTool(request, 'save_context', {
    contextId,
    requestId: uuidv7(),
    kind: 'decision',
    status: 'confirmed',
    title,
    summary: 'summary from the authoritative store',
    content: 'authoritative content body',
    scopes: ['project:recl'],
    sensitivity: 'internal',
    sources: [
      {
        sourceId: 's1',
        type: 'github_commit',
        uri: 'https://github.com/some-org/some-repo/commit/a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6a7b8c9d0',
        trust: 'primary_source',
      },
    ],
  });
  expect(saved.isError, JSON.stringify(saved.payload)).toBe(false);
  expect(saved.payload.contextId).toBe(contextId);
  expect(saved.payload.contentRevision).toBe(1);
  return contextId;
}

test('Direct Get BFF serves an MCP-created Context with honest auth/404 states', async ({ request }) => {
  const contextId = await saveContext(request, 'BFF Direct Get decision');
  const auth = { Authorization: `Bearer ${MCP_TOKEN}` };

  const found = await request.get(`/api/v1/contexts/${contextId}`, { headers: auth });
  expect(found.status()).toBe(200);
  expect(found.headers()['cache-control']).toBe('no-store');
  const body: any = await found.json();
  expect(body.id).toBe(contextId);
  expect(body.kind).toBe('decision');
  expect(body.status).toBe('confirmed');
  expect(body.title).toBe('BFF Direct Get decision');
  expect(body.contentRevision).toBe(1);
  expect(body.sensitivity).toBe('internal');
  expect(body.scopes).toEqual(['project:recl']);
  expect(body.sources).toHaveLength(1);
  expect(body.sources[0].sourceId).toBe('s1');
  expect(body.sources[0].type).toBe('github_commit');
  expect(body.sources[0].trust).toBe('primary_source');
  // Client-submitted sources stay unverified, and internal fields never leak.
  expect(body.sources[0].verification).toBe('unverified');
  expect(body).not.toHaveProperty('ownerId');
  expect(body).not.toHaveProperty('tenantId');
  expect(body).not.toHaveProperty('storageRevision');

  const unauthenticated = await request.get(`/api/v1/contexts/${contextId}`);
  expect(unauthenticated.status()).toBe(401);
  expect(unauthenticated.headers()['www-authenticate']).toBe('Bearer');

  const missing = await request.get(`/api/v1/contexts/${uuidv7()}`, { headers: auth });
  expect(missing.status()).toBe(404);
  expect(await missing.json()).toEqual({ error: 'NOT_FOUND', message: 'Context not found' });

  const malformed = await request.get('/api/v1/contexts/not-a-uuid', { headers: auth });
  expect(malformed.status()).toBe(400);
  expect((await malformed.json()).error).toBe('INVALID_ID');

  // No enumeration endpoint exists while the revision-pinned scan is gated.
  const collection = await request.get('/api/v1/contexts', { headers: auth });
  expect(collection.status()).toBe(404);
});

test('console Contexts panel renders the authoritative Direct Get result', async ({ page, request }) => {
  const title = `Console Direct Get ${Date.now()}`;
  const contextId = await saveContext(request, title);

  // Seed only the short-lived session token the console's AuthStore expects (as the OIDC
  // callback would); OIDC itself stays unconfigured in this environment.
  await page.addInitScript(
    ([token, expiresAt]) => {
      localStorage.setItem('recl.console.accessToken', token);
      localStorage.setItem('recl.console.expiresAtEpochMillis', expiresAt);
    },
    [MCP_TOKEN, String(Date.now() + 3_600_000)],
  );

  await page.goto('/console/contexts');
  const input = page.locator('input[placeholder="contextId (UUIDv7)"]');
  const getButton = page.getByRole('button', { name: 'Get' });
  await input.fill(contextId);
  // Pointer activation must work on both viewports: the mobile layout stacks the controls.
  await getButton.click();

  await expect(page.getByText(title)).toBeVisible();
  await expect(page.getByText('authoritative content body')).toBeVisible();
  await expect(page.getByText('summary from the authoritative store')).toBeVisible();
  await expect(page.getByText('Not found')).toBeHidden();
  await expect(page).toHaveURL(new RegExp(`/console/contexts\\?contextId=${contextId}$`));
  expect(page.url()).not.toContain(MCP_TOKEN);

  // A valid-but-missing id renders the same Not found card (never cached prior data).
  await input.fill(uuidv7());
  await getButton.click();
  await expect(page.getByText('Not found')).toBeVisible();
  await expect(page.getByText(title)).toBeHidden();
});

test('contextId deep link loads the Context directly and survives a reload', async ({ page, request }) => {
  const title = `Deep Link Direct Get ${Date.now()}`;
  const contextId = await saveContext(request, title);

  await page.addInitScript(
    ([token, expiresAt]) => {
      localStorage.setItem('recl.console.accessToken', token);
      localStorage.setItem('recl.console.expiresAtEpochMillis', expiresAt);
    },
    [MCP_TOKEN, String(Date.now() + 3_600_000)],
  );

  await page.goto(`/console/contexts?contextId=${contextId}`);
  await expect(page.locator('input[placeholder="contextId (UUIDv7)"]')).toHaveValue(contextId);
  await expect(page.getByText(title)).toBeVisible();
  await expect(page.getByText('authoritative content body')).toBeVisible();
  // Only the contextId is in the URL; the session token never is.
  expect(page.url()).not.toContain(MCP_TOKEN);

  await page.reload();
  await expect(page.getByText(title)).toBeVisible();
});
