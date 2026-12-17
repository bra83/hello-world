const assert = require('node:assert/strict');
const { chromium } = require('playwright');

(async () => {
  const url = process.env.CPRED_TEST_URL || 'http://127.0.0.1:8093/build-source/android/app/src/main/assets/web/app/';
  const executablePath = process.env.CPRED_CHROME || undefined;
  const browser = await chromium.launch({ executablePath, headless: true, args: ['--no-sandbox'] });
  const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
  const errors = [];
  page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));
  page.on('response', res => {
    if (res.status() >= 400 && !res.url().endsWith('/favicon.ico')) {
      errors.push(`HTTP_${res.status()}: ${res.url()}`);
    }
  });

  await page.goto(url, { waitUntil: 'networkidle' });
  await page.waitForFunction(() => window.__cpredUiReady === true, { timeout: 15000 });

  // 1. Create a new Solo character via UI & save
  await page.locator('.bottom-nav [data-tab="sheet"]').click();
  await page.locator('#newCharacterBtn').click();
  await page.waitForFunction(() => document.body.dataset.activeTab === 'create');
  await page.locator('#nameInput').fill('V-Sim-4191');
  await page.locator('.bottom-nav [data-tab="sheet"]').click();
  await page.locator('#saveCharacterBtn').click();
  await page.waitForFunction(() => document.querySelector('#footerName')?.textContent === 'V-Sim-4191', { timeout: 5000 });

  // 2. Switch Atlas to Vehicle mode
  await page.locator('.bottom-nav [data-tab="atlas"]').click();
  await page.waitForSelector('#tab-atlas.active');
  await page.locator('#atlasTravelMode').selectOption('vehicle');

  // 3. Open Combat tab & verify weapon/ammo/HP/SP controls are populated
  await page.locator('.bottom-nav [data-tab="combat"]').click();
  const combatHp = await page.locator('#combatPlayerHp').textContent();
  assert.ok(combatHp && combatHp.includes('/'), 'Combat HP should be populated: ' + combatHp);

  const openMoreTab = async (tab) => {
    await page.locator('#moreNavBtn').click();
    const link = page.locator(`#moreSheet [data-open-tab="${tab}"]`).first();
    if (!(await link.isVisible())) await page.locator('#moreSheet .more-advanced > summary').click();
    await link.click();
    await page.waitForSelector(`#tab-${tab}.active`);
  };

  // 4. Open NET tab via More sheet & load ssp_net_arch_05 (10 floors)
  await page.locator('.bottom-nav [data-tab="table"]').click();
  await openMoreTab('net');
  const sspOpts = await page.locator('#netSingleShotSelect option').count();
  assert.equal(sspOpts, 6, 'Expected all 6 Single Shot Pack NET architectures in #netSingleShotSelect');
  await page.locator('#netSingleShotSelect').selectOption('ssp_net_arch_05');
  await page.locator('#netSingleShotActivateBtn').click();
  const ssp5Floors = await page.locator('#netArchitecture .net-floor').count();
  assert.equal(ssp5Floors, 10, 'Small Corp Facility (ssp_net_arch_05) should render 10 floors');

  // 5. Open Vehicle tab & start a Hot Pursuit chase
  await openMoreTab('vehicle');
  await page.locator('#chaseStartBtn').click();
  const chaseVisible = await page.locator('#chaseRuntime').evaluate(el => !el.classList.contains('hidden'));
  assert.equal(chaseVisible, true, 'Hot Pursuit runtime should become visible after starting chase');

  // 6. Open Stories tab (Hope Reborn / Street Stories)
  await openMoreTab('stories');
  const storiesCount = await page.locator('#streetStoryMission option').count();
  assert.ok(storiesCount >= 1, 'Street Stories missions should load: ' + storiesCount);

  // 6b. Switch Ally Control Mode on Table tab (MESTRE -> EU -> MESTRE COM CURADORIA)
  await page.locator('.bottom-nav [data-tab="table"]').click();
  await page.waitForSelector('#tab-table.active');
  if (await page.locator('#homeContinueBtn').isVisible().catch(() => false)) {
    await page.locator('#homeContinueBtn').click();
  }
  await page.locator('#allyControlMode').selectOption('EU');
  await page.locator('#allyControlMode').selectOption('MESTRE COM CURADORIA');
  const curationVisible = await page.locator('#allyCurationBar').evaluate(el => !el.classList.contains('hidden'));
  assert.equal(curationVisible, false, 'Free-text approval must not bypass per-member proposals');
  assert.equal(await page.locator('#allyControlMode').inputValue(), 'MESTRE COM CURADORIA');

  // 6c. Open Sheet tab: verify Therapy is disabled without a real Medtech, then create a Medtech in roster and load Single Shot pregen (500eb)
  await page.locator('.bottom-nav [data-tab="sheet"]').click();
  await page.waitForSelector('#tab-sheet.active');
  const noMedtechDisabled = await page.locator('#therapyStartBtn').isDisabled();
  assert.equal(noMedtechDisabled, true, 'Therapy must be disabled when no real Medtech clinician is available');

  await page.locator('#newCharacterBtn').click();
  await page.waitForFunction(() => document.body.dataset.activeTab === 'create');
  await page.locator('#nameInput').fill('Dra. Trauma');
  await page.locator('#roleSelect').selectOption('medtech');
  await page.locator('.bottom-nav [data-tab="sheet"]').click();
  await page.locator('#saveCharacterBtn').click();
  await page.waitForFunction(() => document.querySelector('#footerName')?.textContent === 'Dra. Trauma', { timeout: 5000 });

  await page.locator('#newCharacterBtn').click();
  await page.waitForFunction(() => document.body.dataset.activeTab === 'create');
  await page.locator('#loadSingleShotPregenBtn').click();
  await page.locator('.bottom-nav [data-tab="sheet"]').click();
  await page.waitForSelector('#tab-sheet.active');
  await page.locator('#saveCharacterBtn').click();
  await page.waitForTimeout(400);
  await page.locator('#therapyStartBtn').click();
  await page.waitForSelector('#therapyResolveBtn', { timeout: 5000 });
  await page.locator('#therapyResolveBtn').click();
  await page.waitForSelector('#therapyStartBtn', { timeout: 5000 });

  // 6d. Set Atlas travelMode=vehicle and Ally Control Mode on active character before reload
  await page.locator('.bottom-nav [data-tab="atlas"]').click();
  await page.waitForSelector('#tab-atlas.active');
  await page.locator('#atlasTravelMode').selectOption('vehicle');
  await page.waitForTimeout(200);
  await page.locator('.bottom-nav [data-tab="table"]').click();
  await page.waitForSelector('#tab-table.active');
  await page.locator('#allyControlMode').selectOption('MESTRE COM CURADORIA');
  await page.waitForTimeout(200);

  // 7. Reload and verify ally control mode & Atlas travelMode survive
  await page.reload({ waitUntil: 'networkidle' });
  await page.waitForFunction(() => window.__cpredUiReady === true, { timeout: 15000 });
  if (await page.locator('#homeContinueBtn').isVisible().catch(() => false)) {
    await page.locator('#homeContinueBtn').click();
  }
  const reloadedAllyMode = await page.locator('#allyControlMode').inputValue();
  assert.equal(reloadedAllyMode, 'MESTRE COM CURADORIA', 'Ally control mode should persist after reload');
  await page.locator('.bottom-nav [data-tab="atlas"]').click();
  await page.waitForSelector('#tab-atlas.active');
  const reloadedTravelMode = await page.locator('#atlasTravelMode').inputValue();
  assert.equal(reloadedTravelMode, 'vehicle', 'Atlas travelMode should persist after reload');

  assert.deepEqual(errors, [], 'Unexpected browser errors during gameplay UI simulation: ' + errors.join('\n'));
  console.log('PASS: Playwright UI gameplay simulation (Create -> Atlas -> Combat -> NET -> Vehicle Chase -> Stories -> Ally Modes -> Therapy -> Reload)');
  await browser.close();
})().catch(err => {
  console.error(err);
  process.exit(1);
});
