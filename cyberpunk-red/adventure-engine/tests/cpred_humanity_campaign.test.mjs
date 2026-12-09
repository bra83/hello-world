import test from 'node:test';
import assert from 'node:assert/strict';
import {humanityPenaltyForCyberware,maximumHumanity,cyberpsychosisState} from '../adapter/cpred_humanity.mjs';
test('Humanity penalties omit uninstalled and medical items, preserve zero-loss cosmetics',()=>{
 assert.equal(maximumHumanity({baseEmp:6,cyberware:[{humanityLossPreset:7},{humanityLossPreset:14,borgware:true},{humanityLossPreset:7,installed:false},{humanityLossPreset:7,medicalGrade:true},{humanityLossPreset:0}]}),54);
 assert.equal(humanityPenaltyForCyberware({humanityLossPreset:7,maxHumanityPenaltyEligible:false}),0);
});
test('Negative Humanity changes control; EMP zero alone does not',()=>{
 for(const [value,emp,gm] of [[-1,0,true],[0,0,false],[9,0,false],[10,1,false],[19,1,false],[20,2,false],[30,3,false]]){
  const x=cyberpsychosisState({humanity:value});assert.equal(x.emp,emp);assert.equal(x.gmControl,gm);
 }
});
