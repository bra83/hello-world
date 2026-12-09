import test from 'node:test';
import assert from 'node:assert/strict';
import {roleImprovementQuote,improveRole} from '../adapter/character_rules.mjs';
import {initialRoleAbilityState,validateRoleAbilityState} from '../adapter/cpred_role_abilities.mjs';
const make=(role,rank=4)=>({role,roleAbilityRank:rank,improvementPoints:1000,roleHistory:[{role,rank,active:true}],roleAbilityState:initialRoleAbilityState({role,rank,rng:()=>0})});
test('all ten role upgrades preserve previous character and debit exact IP',()=>{
 for(const role of ['solo','tech','medtech','netrunner','media','lawman','exec','fixer','nomad','rockerboy']){
  const c=make(role),before=JSON.stringify(c),state=c.roleAbilityState;
  let opts={};
  if(role==='solo')opts.allocation={...state.combatAwareness,spotWeakness:state.combatAwareness.spotWeakness+1};
  if(role==='tech'){let a={...state.maker};a.field++;a.upgrade++;opts.allocation=a;}
  if(role==='medtech')opts.allocation={...state.medicine,surgery:state.medicine.surgery+1};
  const x=improveRole(c,opts);assert.equal(x.ok,true,role+': '+x.reason);assert.equal(x.character.roleAbilityRank,5);assert.equal(x.character.roleHistory[0].rank,5);assert.equal(x.ipAfter,700);assert.equal(validateRoleAbilityState(x.character).ok,true);assert.equal(JSON.stringify(c),before);
 }
});
test('role rank, IP, history, and allocation guards',()=>{
 assert.equal(roleImprovementQuote(make('solo',10)).reason,'rank-cap');
 assert.equal(improveRole({...make('netrunner'),improvementPoints:299}).reason,'insufficient-ip');
 assert.equal(improveRole({...make('netrunner'),roleHistory:[]}).reason,'role-history-mismatch');
 assert.equal(improveRole(make('solo')).reason,'invalid-combat-awareness');
 assert.equal(improveRole(make('medtech')).reason,'invalid-medicine-increment');
});
