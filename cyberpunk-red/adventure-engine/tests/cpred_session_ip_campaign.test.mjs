import test from 'node:test';
import assert from 'node:assert/strict';
import {awardSessionIp} from '../adapter/character_rules.mjs';
const c={improvementPoints:120,campaignState:{campaignId:'campaign-1'}};
const evidence={sessionId:'session-1',campaignId:'campaign-1',amount:40,rationale:'Session review',confirmed:true};
test('explicit session award is immutable, durable and cannot be paid twice',()=>{
 const x=awardSessionIp(c,evidence);assert.equal(x.ok,true);assert.equal(x.character.improvementPoints,160);assert.equal(c.improvementPoints,120);
 const reopened=JSON.parse(JSON.stringify(x.character));
 assert.equal(awardSessionIp(reopened,evidence).replayed,true);
 assert.equal(awardSessionIp(reopened,{...evidence,amount:60}).reason,'IP_SESSION_ALREADY_AWARDED');
 assert.equal(awardSessionIp(reopened,{...evidence,rationale:'different'}).reason,'IP_SESSION_ALREADY_AWARDED');
});
test('session award rejects missing confirmation, scope, fractions and overflow',()=>{
 for(const bad of [{confirmed:false},{campaignId:'other'},{sessionId:''},{amount:1.5},{amount:-1},{amount:2147483647},{rationale:''}])assert.equal(awardSessionIp(c,{...evidence,...bad}).ok,false);
 assert.equal(awardSessionIp({...c,improvementPoints:2147483647},evidence).ok,false);
});
