import test from 'node:test';
import assert from 'node:assert/strict';
import { initialRoleAbilityState, validateRoleAbilityState, normalizeCombatAwareness, validateMakerAllocation, validateMedicineAllocation } from '../adapter/cpred_role_abilities.mjs';

test('all ten roles initialize valid rank 1-10 allocations',()=>{
 for(const role of ['solo','tech','medtech','netrunner','media','lawman','exec','fixer','nomad','rockerboy'])
  for(let rank=1;rank<=10;rank++)
   for(const roll of [0,0.25,0.5,0.75,0.999]){
    const roleAbilityState=initialRoleAbilityState({role,rank,rng:()=>roll});
    assert.equal(validateRoleAbilityState({role,roleAbilityRank:rank,roleAbilityState}).ok,true,role+' '+rank+' '+roll);
   }
});
test('reject invalid ranks, unknown roles and malformed allocations',()=>{
 assert.equal(validateRoleAbilityState({role:'fake',roleAbilityRank:4}).ok,false);
 for(const rank of [-1,0,1.5,11,'4'])assert.equal(validateRoleAbilityState({role:'fixer',roleAbilityRank:rank}).ok,false);
 assert.equal(normalizeCombatAwareness({spotWeakness:4,threatDetection:-1},4).ok,false);
 assert.equal(normalizeCombatAwareness({spotWeakness:4,extra:1},4).ok,false);
 assert.equal(normalizeCombatAwareness({spotWeakness:4.5},4).ok,false);
 assert.equal(validateMakerAllocation({field:4,upgrade:4,invention:-1},4).ok,false);
 assert.equal(validateMedicineAllocation({surgery:4,cryosystem:-1},4).ok,false);
 assert.equal(validateRoleAbilityState({role:'netrunner',roleAbilityRank:4,roleAbilityState:{interfaceRank:0}}).ok,false);
});
