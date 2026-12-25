import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

/**
 * Accessibility E2E for the Memory Console (recl #41 completion criteria: a11y + keyboard).
 * Three layers:
 *  1. axe-core (WCAG 2 A/AA) on every panel on both viewports — critical/serious must be zero.
 *  2. Structural landmarks: one h1 per page, nav/main landmarks, aria-current on the active link.
 *  3. Keyboard: the skip link is the first tab stop and moves focus into the main landmark.
 * The panels render honest Unsupported states, so this also keeps those states readable.
 */

const ROUTES: Array<[string, string]> = [
  ['/console/', 'Overview'],
  ['/console/search', 'Search'],
  ['/console/contexts', 'Contexts'],
  ['/console/sources', 'Sources / Provenance'],
  ['/console/relations', 'Relations'],
  ['/console/pinned', 'Pinned'],
  ['/console/operations', 'Operations'],
];

for (const [route, heading] of ROUTES) {
  test(`axe: no critical/serious violations on ${route}`, async ({ page }) => {
    await page.goto(route);
    await expect(page.locator('text=recl Memory Console')).toBeVisible();

    const results = await new AxeBuilder({ page })
      .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
      .analyze();

    const blocking = results.violations
      .filter((violation) => violation.impact === 'critical' || violation.impact === 'serious')
      .map((violation) => ({
        id: violation.id,
        impact: violation.impact,
        help: violation.help,
        targets: violation.nodes.map((node) => node.target.join(' ')),
      }));

    expect(blocking).toEqual([]);
  });

  test(`structure: landmarks and one h1 on ${route}`, async ({ page }) => {
    await page.goto(route);

    // Exactly one page-level heading, matching the panel's route.
    const headings = page.locator('h1');
    await expect(headings).toHaveCount(1);
    await expect(headings.first()).toHaveText(heading);

    // Sidebar is a labeled navigation landmark; main content is a main landmark.
    await expect(page.locator('[role="navigation"][aria-label="Console panels"]')).toBeVisible();
    await expect(page.locator('[role="main"]')).toBeVisible();

    // The active panel's link announces itself with aria-current="page".
    const current = page.locator('[role="navigation"] a[aria-current="page"]');
    if (route === '/console/') {
      // The overview link href is "/console/"; it is the active item on the home route.
      await expect(current).toHaveCount(1);
      await expect(current).toHaveAttribute('href', '/console/');
    } else {
      await expect(current).toHaveCount(1);
      await expect(current).toHaveAttribute('href', route);
    }
  });
}

test('skip link is the first tab stop and moves focus into main', async ({ page }) => {
  await page.goto('/console/contexts');

  await page.keyboard.press('Tab');
  const skip = page.locator('a[href="#main-content"]');
  await expect(skip).toBeFocused();

  // Activating the skip link must not navigate; it moves focus to the main landmark.
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/\/console\/contexts$/);
  const focusInfo = await page.evaluate(() => {
    const el = document.activeElement;
    return el ? { id: el.id, role: el.getAttribute('role') } : null;
  });
  expect(focusInfo).toEqual({ id: 'main-content', role: 'main' });
});

test('page declares a language and keeps keyboard focus in the document', async ({ page }) => {
  await page.goto('/console/contexts');
  const language = await page.locator('html').getAttribute('lang');
  expect(language).not.toBeNull();
  expect(language!.trim().length).toBeGreaterThan(0);

  // The skip link + nav links must be reachable without a pointer.
  await page.keyboard.press('Tab');
  await expect(page.locator('a[href="#main-content"]')).toBeFocused();
  await page.keyboard.press('Tab');
  const second = await page.evaluate(() => document.activeElement?.getAttribute('href'));
  expect(second).toBe('/console/');
});
