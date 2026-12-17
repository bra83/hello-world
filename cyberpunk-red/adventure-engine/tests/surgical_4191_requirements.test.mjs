import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import {
  SINGLE_SHOT_NET_ARCHITECTURES,
} from '../runtime/single_shot_pregen_factory.js';
import {
  importSourceArchitecture,
  connectedFloorIndices,
  moveToFloor,
  setSourceArchitectureFloor,
  backdoor,
  eyeDee,
  controlNode,
  zapCurrent,
  pathfinder,
  startNetTurn,
} from '../adapter/cpred_netrun.js';
import { startTherapy, resolveTherapy, THERAPIES } from '../adapter/cpred_therapy.js';
import { rollD10Critical, rollDamage } from '../adapter/cpred_combat.js';
import { ensureLivingWorldV3State, advanceLivingWorldV3 } from '../adapter/cpred_living_world_v3.js';

test('All 6 Single Shot Pack NET architectures support graph-based navigation and reject unconnected jumps', () => {
  const ids = Object.keys(SINGLE_SHOT_NET_ARCHITECTURES);
  assert.deepEqual(ids, [
    'ssp_net_arch_01',
    'ssp_net_arch_02',
    'ssp_net_arch_03',
    'ssp_net_arch_04',
    'ssp_net_arch_05',
    'ssp_net_arch_06',
  ]);

  for (const id of ids) {
    const arch = SINGLE_SHOT_NET_ARCHITECTURES[id];
    const state = importSourceArchitecture(arch, { nodeIndex: 0 });
    assert.ok(state, `Expected valid state for ${id}`);
    assert.equal(state.floors.length, arch.nodes.length);
    assert.ok(Array.isArray(state.edges) && state.edges.length > 0, `Expected edges for ${id}`);
    if (state.floors.length >= 3) {
      const illegal = moveToFloor(state, state.floors.length - 1);
      assert.equal(illegal.ok, false);
      assert.equal(illegal.reason, 'unconnected-floor');
      const illegalSet = setSourceArchitectureFloor(state, state.floors.length - 1);
      assert.equal(illegalSet.ok, false);
      assert.equal(illegalSet.reason, 'unconnected-floor');
    }
  }
});

test('Small Corp Facility (ssp_net_arch_05) full traversal on BOTH branches A and B without state faking', () => {
  const arch5 = SINGLE_SHOT_NET_ARCHITECTURES.ssp_net_arch_05;
  assert.equal(arch5.nodes.length, 10);
  let rk = 0;
  const hitRng = () => (rk++ % 2 === 0 ? 0.9 : 0.1);

  // Branch A: f1 -> f2 -> f3 -> f1a -> f2a -> f3a
  const stateA = importSourceArchitecture(arch5, { nodeIndex: 0 });
  startNetTurn(stateA, 8);
  assert.equal(pathfinder(stateA, 8, () => 0.8).ok, true);
  assert.equal(backdoor(stateA, 8, () => 0.8).success, true); // f1 -> f2 (1)
  assert.equal(stateA.currentFloor, 1);
  assert.equal(eyeDee(stateA, 8, () => 0.8).success, true); // f2 file
  assert.equal(moveToFloor(stateA, 2).ok, true); // f3 (Raven)
  assert.deepEqual(connectedFloorIndices(stateA, 2).sort((a, b) => a - b), [1, 3, 6]);
  for (let i = 0; i < 15 && stateA.currentFloor === 2; i++) {
    if (stateA.actionsUsed >= stateA.actionsMax) startNetTurn(stateA, 8);
    zapCurrent(stateA, 8, hitRng);
  }
  assert.equal(stateA.currentFloor, 3); // f1a (password)
  if (stateA.actionsUsed >= stateA.actionsMax) startNetTurn(stateA, 8);
  assert.equal(backdoor(stateA, 8, () => 0.8).success, true); // f1a -> f2a (4)
  assert.equal(stateA.currentFloor, 4);
  for (let i = 0; i < 15 && stateA.currentFloor === 4; i++) {
    if (stateA.actionsUsed >= stateA.actionsMax) startNetTurn(stateA, 8);
    zapCurrent(stateA, 8, hitRng);
  }
  assert.equal(stateA.currentFloor, 5); // f3a (root A)
  if (stateA.actionsUsed >= stateA.actionsMax) startNetTurn(stateA, 8);
  assert.equal(controlNode(stateA, 8, () => 0.8).success, true);
  assert.equal(stateA.floors[5].nodeId, 'f3a');

  // Branch B: f1 -> f2 -> f3 -> f1b -> f2b -> f3b -> f4b
  const stateB = importSourceArchitecture(arch5, { nodeIndex: 0 });
  startNetTurn(stateB, 8);
  assert.equal(backdoor(stateB, 8, () => 0.8).success, true); // f1 -> f2 (1)
  assert.equal(moveToFloor(stateB, 2).ok, true); // f3 (Raven)
  for (let i = 0; i < 15 && stateB.currentFloor === 2; i++) {
    if (stateB.actionsUsed >= stateB.actionsMax) startNetTurn(stateB, 8);
    zapCurrent(stateB, 8, hitRng);
  }
  // Return to f3 (2) and take branch B -> f1b (6, non-linear jump +4!)
  assert.equal(moveToFloor(stateB, 2).ok, true);
  assert.equal(moveToFloor(stateB, 6).ok, true);
  assert.equal(stateB.currentFloor, 6);
  // Illegal jump from f1b (6) to f1a (3) must be rejected
  assert.equal(moveToFloor(stateB, 3).ok, false);
  if (stateB.actionsUsed >= stateB.actionsMax) startNetTurn(stateB, 8);
  assert.equal(backdoor(stateB, 8, () => 0.8).success, true); // f1b -> f2b (7)
  assert.equal(stateB.currentFloor, 7);
  for (let i = 0; i < 20 && stateB.currentFloor === 7; i++) {
    if (stateB.actionsUsed >= stateB.actionsMax) startNetTurn(stateB, 8);
    zapCurrent(stateB, 8, hitRng);
  }
  assert.equal(stateB.currentFloor, 8); // f3b
  if (stateB.actionsUsed >= stateB.actionsMax) startNetTurn(stateB, 8);
  assert.equal(controlNode(stateB, 8, () => 0.8).success, true);
  assert.equal(moveToFloor(stateB, 9).ok, true); // f4b (root B)
  if (stateB.actionsUsed >= stateB.actionsMax) startNetTurn(stateB, 8);
  assert.equal(controlNode(stateB, 8, () => 0.8).success, true);
  assert.equal(stateB.floors[9].nodeId, 'f4b');
});

const pkgRoot = path.resolve('build-source/android/app/src/main/assets/web');
test('Packaged build-source assets match reviewed Single Shot Pack & cpred_netrun (no silent skip when required)', {skip:process.env.CPRED_REQUIRE_PACKAGED!=='1'&&!fs.existsSync(pkgRoot)}, async () => {
  if (process.env.CPRED_REQUIRE_PACKAGED === '1') {
    assert.ok(fs.existsSync(pkgRoot), 'CPRED_REQUIRE_PACKAGED=1 requires build-source at ' + pkgRoot);
  }
  if (!fs.existsSync(pkgRoot)) return;
  const pkgFactory = await import(pathToFileURL(path.join(pkgRoot, 'app/single_shot_pregen_factory.js')).href);
  const pkgNetrun = await import(pathToFileURL(path.join(pkgRoot, 'adapter/cpred_netrun.js')).href);
  assert.equal(pkgFactory.SINGLE_SHOT_NET_ARCHITECTURES.ssp_net_arch_05.nodes.length, 10);
  assert.equal(typeof pkgNetrun.moveToFloor, 'function');
  assert.equal(typeof pkgNetrun.connectedFloorIndices, 'function');
});

test('Therapy validates normal, positive critical, negative critical fumble rolls, and Living World .state continuity', () => {
  const valid = startTherapy({
    therapyId: 'humanity_standard',
    clinicianId: 'medtech-2',
    patientId: 'char-1',
    clinicianRole: 'medtech',
    startedAtMinute: 120,
  });
  assert.equal(valid.ok, true);

  // Normal roll
  const normalD10 = rollD10Critical(() => 0.5); // first=6, total=6
  assert.equal(normalD10.first, 6);
  const d6s = rollDamage(2, () => 0.5).rolls; // [4, 4]
  const resNormal = resolveTherapy({
    plan: valid.plan,
    nowMinute: valid.plan.completesAtMinute,
    tech: 6,
    medicalTech: 6,
    currentHumanity: 30,
    baseEmp: 6,
    roll: normalD10,
    humanityRolls: d6s,
  });
  assert.equal(resNormal.ok, true);
  assert.equal(resNormal.success, true);
  assert.equal(resNormal.newHumanity, 38);

  // Positive critical (natural 10 + extra)
  const critPos = rollD10Critical(() => 0.99); // first=10, extra=10, total=20
  assert.equal(critPos.kind, 'critical-success');
  const resCritPos = resolveTherapy({
    plan: valid.plan,
    nowMinute: valid.plan.completesAtMinute,
    tech: 3,
    medicalTech: 2,
    currentHumanity: 30,
    baseEmp: 6,
    roll: critPos,
    humanityRolls: [5, 5],
  });
  assert.equal(resCritPos.success, true);
  assert.equal(resCritPos.newHumanity, 40);

  // Negative critical fumble (1 - 10 = -9)
  let seq = 0;
  const critNeg = rollD10Critical(() => (seq++ === 0 ? 0.0 : 0.99)); // first=1, extra=10, total=-9
  assert.equal(critNeg.kind, 'critical-failure');
  const resCritNeg = resolveTherapy({
    plan: valid.plan,
    nowMinute: valid.plan.completesAtMinute,
    tech: 6,
    medicalTech: 6,
    currentHumanity: 30,
    baseEmp: 6,
    roll: critNeg,
    humanityRolls: [6, 6],
  });
  assert.equal(resCritNeg.success, false);
  assert.equal(resCritNeg.newHumanity, 30);

  // Living World returns { ok, state, summary, source } — only .state is persisted
  const lw0 = ensureLivingWorldV3State({});
  const lwAdv = advanceLivingWorldV3(lw0, { toMinute: valid.plan.completesAtMinute, locationId: 'watson' });
  assert.equal(lwAdv.ok, true);
  assert.ok(lwAdv.state && lwAdv.state.lastMinute >= valid.plan.completesAtMinute);
  assert.equal(lwAdv.state.ok, undefined);
});
