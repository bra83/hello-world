import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {SINGLE_SHOT_NET_ARCHITECTURES} from '../runtime/single_shot_pregen_factory.js';
import {importSourceArchitecture,setSourceArchitectureFloor} from '../adapter/cpred_netrun.js';
import {startTherapy,resolveTherapy} from '../adapter/cpred_therapy.js';

test('new Single Shot imports cannot enter a deep floor or uncover another branch',()=>{
  for(const a of Object.values(SINGLE_SHOT_NET_ARCHITECTURES)){
    const s=importSourceArchitecture(a,{nodeIndex:a.nodes.length-1});
    assert.equal(s.floors[s.currentFloor].nodeId,a.accessPoint);
    assert.equal(s.floors.filter(f=>f.revealed).length,1);
    assert.equal(setSourceArchitectureFloor(s,a.nodes.length-1).ok,false);
  }
});
test('therapy still rejects self-treatment, non-Medtech and early completion',()=>{
  const base={therapyId:'humanity_standard',patientId:'patient',clinicianId:'medtech',clinicianRole:'medtech',startedAtMinute:0};
  assert.equal(startTherapy({...base,clinicianId:'patient'}).ok,false);
  assert.equal(startTherapy({...base,clinicianRole:'solo'}).ok,false);
  const out=startTherapy(base);
  assert.equal(out.ok,true);
  assert.equal(resolveTherapy({plan:out.plan,nowMinute:10079,baseEmp:6,currentHumanity:30,tech:8,medicalTech:8}).reason,'therapy-not-complete');
});
const app=path.resolve('build-source/android/app/src/main/assets/web/app');
const packaged=fs.existsSync(path.join(app,'sheets.js'));
if(process.env.CPRED_REQUIRE_PACKAGED==='1')assert.ok(packaged,'Real assembled UI assets required');
test('packaged ally getters preserve legacy save and structured approval submits exact proposed action',{skip:!packaged},async()=>{
  const {CharacterWorkbenchUI}=await import(pathToFileURL(path.join(app,'sheets.js')).href);
  const c={characterId:'old',stateVersion:8,campaignState:{}};
  const ui=Object.create(CharacterWorkbenchUI.prototype);
  ui.character=()=>c;
  const initial=JSON.stringify(c);
  ui.ensureAllyControl(c);ui.memberMode(c,'npc1');ui.memberSuggestion({memberId:'npc1',name:'Aliado'},c);
  assert.equal(JSON.stringify(c),initial);
  const ac=ui.ensureAllyControl(c,true);
  ac.byMember.npc1={mode:'MESTRE COM CURADORIA'};
  ac.proposals.push({id:'p1',memberId:'npc1',memberName:'Aliado',sceneId:'street',suggestion:'Aguardar em cobertura.',status:'pending'});
  const calls=[];
  ui.bridge={commitMechanic:async(action,character,evidence)=>{calls.push({action,evidence});return{ok:true}}};
  ui.renderSession=()=>{};
  ui.toast=()=>{};
  ui.sendSession=async command=>calls.push({command});
  await ui.resolveMemberProposal('p1',true);
  assert.equal(calls.length,2);
  assert.equal(calls[0].action,'ally_proposal_approve');
  assert.deepEqual(calls[1].command,{memberId:'npc1',proposalId:'p1',authId:'p1',sceneId:'street',actionText:'Aguardar em cobertura.'});
  assert.deepEqual(c.campaignState.allyControl.usedAuthorizations,[]); // consumed only by the native turn boundary
});
