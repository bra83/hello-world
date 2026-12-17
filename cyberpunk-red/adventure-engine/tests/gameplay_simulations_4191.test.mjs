import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import fs from 'node:fs';
const ROOT = path.resolve(import.meta.dirname, '../../..');
const PACKAGED_ADAPTER = path.join(ROOT, 'build-source/android/app/src/main/assets/web/adapter');
const SOURCE_ADAPTER = path.resolve(import.meta.dirname, '../adapter');
if (process.env.CPRED_REQUIRE_PACKAGED === '1' && !fs.existsSync(PACKAGED_ADAPTER)) {
  throw new Error('CPRED_REQUIRE_PACKAGED=1 set but packaged adapter missing: ' + PACKAGED_ADAPTER);
}
const WEB_ADAPTER = fs.existsSync(PACKAGED_ADAPTER) ? PACKAGED_ADAPTER : SOURCE_ADAPTER;

const loadMod = (p) => import(pathToFileURL(p).href);

test('Gameplay 1: Complete character -> economy -> combat (ROF, aimed head, autofire, melee, crit, death save)', async () => {
  const { createCharacter, validateCharacter } = await loadMod(path.join(WEB_ADAPTER, 'character_rules.js'));
  const { applyPurchase, applySale } = await loadMod(path.join(WEB_ADAPTER, 'cpred_economy.js'));
  const {
    resolveSingleShot,
    resolveAutofire,
    resolveMeleeAttack,
    resolveDeathSave,
  } = await loadMod(path.join(WEB_ADAPTER, 'cpred_combat.js'));

  const char = createCharacter({ method: 'complete', role: 'solo', name: 'Sim Solo' });
  assert.equal(validateCharacter(char).ok, true);
  char.economy = { eurobucks: 1500, equipmentBudget: 500 };
  char.inventory = [];

  // Purchase ammo pack (50eb) from equipmentBudget
  const ammoItem = { id: 'medium_pistol_ammo', name: 'Medium Pistol Ammo (10)', price: 50, quantity: 10, category: 'ammo' };
  const bought = applyPurchase({ character: char, item: ammoItem, quantity: 2 });
  assert.equal(bought.ok, true);
  assert.equal(bought.character.economy.equipmentBudget, 400);
  assert.equal(bought.character.economy.eurobucks, 1500);
  assert.equal(bought.character.inventory[0].quantity, 20);

  // Equip armor and try selling equipped item (must be blocked)
  bought.character.inventory.push({ itemId: 'light_armorjack', quantity: 1, equipped: true });
  const sellEquipped = applySale({ character: bought.character, item: { id: 'light_armorjack', price: 100, quantity: 1 }, quantity: 1 });
  assert.equal(sellEquipped.ok, false);

  const rngSeq = (vals) => {
    let i = 0;
    return () => vals[i++ % vals.length];
  };
  const weapon = 'heavyPistol';
  const hit = resolveSingleShot({
    ref: 8, skill: 6, distance: 5, weapon, targetSp: 11, targetHp: 30,
    defender: { dodge: false }, rng: rngSeq([0.5, 0.5, 0.5, 0.5])
  });
  assert.equal(hit.dv, 13);
  assert.equal(hit.hit, true);

  // Aimed shot to head (-8 penalty): 8 + 6 - 8 + d10(8)=14 > 13 -> hit!
  const aimed = resolveSingleShot({
    ref: 8, skill: 6, distance: 5, weapon, aimedHead: true,
    targetHeadSp: 11, targetSp: 11, targetHp: 30,
    defender: { dodge: false }, rng: rngSeq([0.75, 0.75, 0.75, 0.55])
  });
  assert.equal(aimed.hit, true);
  assert.equal(aimed.aimedHead, true);

  // Autofire: 2d6 * margin capped at maxMultiplier, SP after multiplier
  const auto = resolveAutofire({
    ref: 8, autofireSkill: 6, distance: 10,
    weapon: 'assaultRifle',
    targetSp: 7, targetHp: 30, defender: { dodge: false },
    rng: rngSeq([0.75, 0.5, 0.5])
  });
  assert.equal(auto.hit, true);
  assert.equal(auto.multiplier, 2);

  // Melee halves odd SP rounded up (SP 11 -> 6)
  const melee = resolveMeleeAttack({
    dex: 7, skill: 6, weapon: { id: 'heavy_melee', damageDice: 3, halvesSp: true },
    targetDex: 4, targetEvasion: 2, targetSp: 11, targetHp: 30,
    rng: rngSeq([0.75, 0.1, 0.6, 0.6, 0.6])
  });
  assert.equal(melee.hit, true);
  assert.equal(melee.armor.effectiveSp, 6);

  // Death save: equal to BODY fails
  const dsTie = resolveDeathSave({ body: 7, priorSaves: 0, rng: () => 0.65 });
  assert.equal(dsTie.success, false);
  assert.equal(dsTie.dead, true);
});

test('Gameplay 2: Netrunner across Small Corp Facility (10 floors) + Forced Jack Out', async () => {
  const {
    netActionsForInterface,
    startNetTurn,
    pathfinder,
    backdoor,
    slideCurrent,
    scanner,
    resolveUnsafeJackOut,
  } = await loadMod(path.join(WEB_ADAPTER, 'cpred_netrun.js'));

  assert.equal(netActionsForInterface(4), 3);

  const state = {
    version: 2,
    jackedIn: true,
    currentFloor: 0,
    actionsUsed: 0,
    actionsMax: 3,
    turn: 1,
    floors: [
      { id: 'f1', floor: '1', type: 'password', dv: 8, revealed: true, passed: false },
      { id: 'f2', floor: '2', type: 'file', dv: 8, revealed: false, identified: false },
      { id: 'f3', floor: '3', type: 'blackIce', label: 'Raven', iceId: 'raven', rez: 15, maxRez: 15, defense: 2, perception: 4, speed: 4, attack: 4, revealed: false },
      { id: 'f1b', floor: '1b', type: 'password', dv: 10, revealed: false, passed: false },
      { id: 'f2b', floor: '2b', type: 'blackIce', label: 'Kraken', iceId: 'kraken', rez: 30, maxRez: 30, defense: 4, perception: 6, speed: 6, attack: 6, revealed: false },
      { id: 'f4b', floor: '4b', type: 'control', dv: 10, revealed: false, controlled: false },
    ],
  };

  const scanRes = scanner(state, 4, 6, () => 0.75);
  assert.equal(scanRes.ok, true);
  assert.equal(scanRes.found, true);

  const pf = pathfinder(state, 4, () => 0.75);
  assert.equal(pf.ok, true);
  assert.ok(pf.revealed >= 1);

  const bd = backdoor(state, 4, () => 0.75); // 4+8=12 > 8 -> pass & advance to floor 2
  assert.equal(bd.success, true);
  assert.equal(state.currentFloor, 1);

  // New turn -> advance to Raven floor & Slide once per turn (4+8=12 vs 4+2=6 -> success)
  startNetTurn(state, 4);
  state.currentFloor = 2;
  const sl1 = slideCurrent(state, 4, (() => { let i = 0; return () => [0.75, 0.15][i++ % 2]; })());
  assert.equal(sl1.ok, true);
  assert.equal(sl1.success, true);

  // Second Slide on same turn must be rejected
  state.currentFloor = 2;
  state.floors[2].slid = false;
  const sl2 = slideCurrent(state, 4, () => 0.75);
  assert.equal(sl2.ok, false);
  assert.equal(sl2.reason, 'slide-already-used-this-turn');

  // Encounter Giant Black ICE and test resolveUnsafeJackOut
  const giantState = {
    jackedIn: true,
    currentFloor: 0,
    actionsUsed: 0,
    actionsMax: 3,
    turn: 2,
    floors: [{ id: 'g1', floor: '1', type: 'blackIce', iceId: 'giant', encountered: true, rez: 25, maxRez: 25, defense: 4, perception: 4, speed: 6, attack: 8 }],
  };
  const fjo = resolveUnsafeJackOut({
    state: giantState,
    character: { derived: { hp: 35, maxHp: 40 }, cyberware: [] },
    rng: () => 0.5,
  });
  assert.equal(fjo.ok, true);
  assert.equal(giantState.jackedIn, false);
  assert.ok(fjo.effects.length >= 1);
});

test('Gameplay 3: Cyberware Surgery & Humanity Therapy', async () => {
  const { startTherapy, resolveTherapy } = await loadMod(path.join(WEB_ADAPTER, 'cpred_therapy.js'));
  const { resolveCyberwareInstallation } = await loadMod(path.join(WEB_ADAPTER, 'cpred_cyberware_surgery.js'));
  const { humanityProfile } = await loadMod(path.join(WEB_ADAPTER, 'cpred_humanity.js'));

  const patient = {
    characterId: 'sim_pat_1',
    stats: { EMP: 6 },
    derived: { humanity: 60, maxHumanity: 60, baseEmp: 6 },
    cyberware: [],
  };
  const item = { id: 'neural_link', name: 'Neural Link', typicalInstall: 'clinic', humanityLossDice: '2d6', humanityLossTypical: 7 };
  const surg = resolveCyberwareInstallation({
    item, clinicianId: 'med_1', patientId: 'sim_pat_1', clinicianRole: 'medtech',
    tech: 8, surgery: 6, character: patient, rng: () => 0.75
  });
  assert.equal(surg.ok, true);
  assert.equal(surg.success, true);

  const afterHum = humanityProfile({ baseEmp: 6, currentHumanity: 44, cyberware: surg.character.cyberware });
  assert.equal(afterHum.emp, 4);
  assert.equal(afterHum.maxHumanity, 58);

  const plan = startTherapy({
    therapyId: 'humanity_standard',
    clinicianId: 'med_1', patientId: 'sim_pat_1', clinicianRole: 'medtech', startedAtMinute: 0,
  });
  assert.equal(plan.ok, true);

  const resolved = resolveTherapy({
    plan: plan.plan,
    nowMinute: 7 * 24 * 60,
    tech: 8, medicalTech: 6,
    currentHumanity: 44, maxHumanity: 58, baseEmp: 6,
    cyberware: [{ id: 'neural_link', installed: true }],
    rng: () => 0.75,
  });
  assert.equal(resolved.ok, true);
  assert.equal(resolved.success, true);
  assert.ok(resolved.newHumanity > 44 && resolved.newHumanity <= 58);
});
