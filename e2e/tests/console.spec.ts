import { expect, test } from '@playwright/test';

/**
 * Memory Console E2E (recl #41): shell rendering, deep-link reloads, navigation, keyboard
 * reachability, and honest Unsupported panels. Runs on desktop and mobile viewports.
 */

const NAV = [
  { label: 'Overview', path: '/' },
  { label: 'Search', path: '/search' },
  { label: 'Contexts', path: '/contexts' },
  { label: 'Sources', path: '/sources' },
  { label: 'Relations', path: '/relations' },
  { label: 'Pinned', path: '/pinned' },
  { label: 'Operations', path: '/operations' },
];

test('console home renders the AppShell sidebar', async ({ page }) => {
  const response = await page.goto('/console/');
  expect(response?.status()).toBe(200);
  await expect(page.locator('text=recl Memory Console')).toBeVisible();
  for (const item of NAV) {
    await expect(page.locator(`a[href="/console${item.path === '/' ? '/' : item.path}"]`)).toBeVisible();
  }
});

test('sidebar navigation moves between panels', async ({ page }) => {
  await page.goto('/console/');
  const contextsLink = page.locator('a[href="/console/contexts"]');
  await contextsLink.waitFor({ state: 'visible' });
  await contextsLink.click({ force: true, timeout: 10_000 });
  await expect(page).toHaveURL(/\/console\/contexts$/);
  await expect(page.locator('text=Direct Get reads the authoritative store')).toBeVisible();

  await page.click('a[href="/console/search"]');
  await expect(page).toHaveURL(/\/console\/search$/);
});

test('deep link to a panel reloads it directly', async ({ page }) => {
  const response = await page.goto('/console/operations');
  expect(response?.status()).toBe(200);
  await expect(page.locator('text=Unsupported').first()).toBeVisible();
  await expect(page.locator('text=Authoritative-store health').first()).toBeVisible();
});

test('sign-in controls reflect unconfigured OIDC honestly', async ({ page }) => {
  await page.goto('/console/');
  // Without RECL_OIDC_ISSUER the app injects no __RECL_OIDC__; the console must not pretend a
  // login button works, nor show a token field.
  await expect(page.locator('text=Sign-in unavailable')).toBeVisible();
  await expect(page.locator('text=Not signed in')).toBeHidden();
  await expect(page.locator('input[placeholder*="access token"]')).toHaveCount(0);
});

test('unsupported panels never fabricate list data', async ({ page }) => {
  await page.goto('/console/contexts');
  await expect(page.locator('text=Unsupported').first()).toBeVisible();
  await expect(page.locator('text=never fabricates list results')).toBeVisible();
  // No fake rows/tables for enumeration.
  await expect(page.locator('table')).toHaveCount(0);
});

test('sidebar links are reachable with the keyboard', async ({ page }) => {
  await page.goto('/console/');
  const contexts = page.locator('a[href="/console/contexts"]');
  await contexts.focus();
  await expect(contexts).toBeFocused();
  // Enter activates the focused link (client-side navigation).
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/\/console\/contexts$/);
});

test('sign-in section stays visible without OIDC settings', async ({ page }) => {
  await page.goto('/console/pinned');
  await expect(page.locator('text=Pinned preview')).toBeVisible();
  await expect(page.locator('text=Sign-in unavailable')).toBeVisible();
});
