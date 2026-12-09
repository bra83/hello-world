import test from 'node:test';
import assert from 'node:assert/strict';
import {acquireRole,multiclassQuote,improveRole,roleRank,roleState} from '../adapter/character_rules.mjs';
import {initialRoleAbilityState} from '../adapter/cpred_role_abilities.mjs';
const make=(rank=4,ip=2000)=>({role:'netrunner',roleAbilityRank:rank,improvementPoints:ip,roleAbilityState:{interfaceRank:rank},roleHistory:[{role:'netrunner',rank,active:true}]});
test('multiclass acquisition preserves previous state and costs 60 IP',()=>{
 for(const role of ['solo','tech','medtech','media','lawman','exec','fixer','nomad','rockerboy']){
 const c=make(),before=JSON.stringify(c);
 const options=role==='solo'?{allocation:{spotWeakness:1}}:role==='tech'?{allocation:{field:1,upgrade:1}}:role==='medtech'?{allocation:{pharmaceuticals:1},pharmaceutical:'speedheal'}:{};
 const x=acquireRole(c,role,options);assert.equal(x.ok,true,role+': '+x.reason);assert.equal(x.ipAfter,1940);assert.equal(roleRank(x.character,'netrunner'),4);assert.equal(roleState(x.character,'netrunner').interfaceRank,4);assert.equal(roleRank(x.character,role),1);assert.equal(JSON.stringify(c),before);assert.equal(multiclassQuote(x.character,'netrunner').reason,'role-already-owned');
 }
});
test('cannot add a new role before rank four, but can improve an older role',()=>{
 let c=acquireRole(make(),'lawman').character;assert.equal(multiclassQuote(c,'fixer').reason,'previous-role-rank-four-required');
 let x=improveRole(c,{roleId:'netrunner'});assert.equal(x.ok,true);c=x.character;assert.equal(c.role,'lawman');assert.equal(c.roleAbilityRank,1);assert.equal(roleState(c,'netrunner').interfaceRank,5);assert.equal(roleRank(c,'netrunner'),5);
 for(let i=0;i<3;i++){x=improveRole(c);assert.equal(x.ok,true);c=x.character}
 assert.equal(multiclassQuote(c,'fixer').ok,true);
 const saved=JSON.parse(JSON.stringify(c));assert.equal(roleRank(saved,'netrunner'),5);assert.equal(roleRank(saved,'lawman'),4);
});
test('invalid or duplicate acquisition never spends IP',()=>{
 assert.equal(acquireRole(make(3),'fixer').reason,'previous-role-rank-four-required');
 assert.equal(acquireRole(make(4,59),'fixer').reason,'insufficient-ip');
 assert.equal(acquireRole(make(),'netrunner').reason,'role-already-owned');
 assert.equal(acquireRole(make(),'tech').reason,'invalid-maker-increment');
 assert.equal(acquireRole(make(),'medtech',{allocation:{pharmaceuticals:1}}).reason,'pharmaceutical-choice-required');
 const c=make();c.roleHistory.push({...c.roleHistory[0],active:false});assert.equal(multiclassQuote(c,'fixer').reason,'role-history-mismatch');
});
