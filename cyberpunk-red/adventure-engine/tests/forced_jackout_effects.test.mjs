import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveUnsafeJackOut,applyBlackIceEffect,resolveAttackProgram,safeJackOut} from '../adapter/cpred_netrun.js';

const runner=(hp=50)=>({derived:{hp,maxHp:hp},campaignState:{worldClock:{elapsedSeconds:60}}});
const ice=(iceId,extra={})=>({type:'blackIce',iceId,encountered:true,active:true,rez:15,...extra});
const net=(floors,extra={})=>({jackedIn:true,turn:2,actionsUsed:1,actionsMax:3,currentFloor:1,floors,cyberdeck:{programs:[],rezzedPrograms:[],programRez:{}},...extra});
const low=()=>0; // deterministic 1 on damage dice
test('forced disconnect applies all encountered ICE, including Slid foes, once per instance',()=>{
 const c=runner(),s=net([ice('wisp',{id:'wisp-1',active:false,slid:true}),ice('wisp',{id:'wisp-1'}),ice('hellhound'),ice('wisp',{rez:0,derezzed:true}),ice('hellhound',{encountered:false,active:false,stealthBypassed:true})],{activeBlackIce:[{id:'wisp-1',iceId:'wisp'}]});
 const r=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(r.ok,true);
 assert.equal(r.effectsApplied,true);
 assert.deepEqual(r.blackIceEffects,['wisp','wisp','hellhound']);
 assert.equal(new Set(r.effects.map(v=>v.instanceKey)).size,3);
 assert.equal(c.derived.hp,46);
 assert.equal(c.campaignState.netStatus.burning,true);
 assert.equal(s.jackedIn,false);
 assert.equal(s.currentFloor,0);
 const repeated=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(repeated.ok,false);
 assert.equal(c.derived.hp,46);
});
test('Giant forces a single disconnect and cannot recursively apply itself indefinitely',()=>{
 const c=runner(),s=net([ice('giant'),ice('wisp')]);
 const r=applyBlackIceEffect({character:c,state:s,iceId:'giant',rng:low});
 assert.equal(r.jackOut.effectsApplied,true);
 assert.equal(r.jackOut.count,2);
 assert.equal(r.jackOut.effects[0].disconnectAlreadyInProgress,true);
 assert.equal(c.derived.hp,43);
 assert.equal(r.afterHp,43);
 assert.equal(s.jackedIn,false);
});
test('program protection remains active until the last unsafe effect; no arbitrary generic damage',()=>{
 const c=runner(),s=net([ice('hellhound'),ice('wisp')],{cyberdeck:{programs:['armor'],rezzedPrograms:['armor'],programRez:{armor:7}}});
 const r=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(r.ok,true);
 assert.equal(c.derived.hp,50);
 assert.equal(c.campaignState.netStatus.burning,true);
 assert.deepEqual(s.cyberdeck.rezzedPrograms,[]);
});
test('program-target ICE resolves on installed target rather than runner HP',()=>{
 const c=runner(),s=net([ice('dragon')],{cyberdeck:{programs:['armor'],rezzedPrograms:['armor'],programRez:{armor:7}}});
 const r=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(r.effects[0].programDamage,6);
 assert.equal(s.cyberdeck.programRez.armor,1);
 assert.equal(c.derived.hp,50);
});
test('unknown encountered ICE fails without discarding the run',()=>{
 const c=runner(),s=net([ice('unknown-ice')]),before=JSON.stringify({s,c});
 const r=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(r.ok,false);
 assert.equal(r.reason,'unknown-encountered-black-ice');
 assert.equal(JSON.stringify({s,c}),before);
});
test('missing character context cannot silently resolve forced disconnection',()=>{
 const s=net([ice('wisp')]),before=JSON.stringify(s);
 assert.equal(resolveUnsafeJackOut({state:s}).ok,false);
 assert.equal(JSON.stringify(s),before);
});
test('safe Jack Out does not apply the final effects',()=>{
 const c=runner(),s=net([ice('wisp')]);
 assert.equal(safeJackOut(s).ok,true);
 assert.equal(c.derived.hp,50);
});
test('legacy summary entries are applied where no floor instance exists',()=>{
 const c=runner(),s=net([],{activeBlackIce:[{id:'ice-1',iceId:'wisp',rez:10},{id:'ice-2',iceId:'wisp',rez:10}]});
 const r=resolveUnsafeJackOut({state:s,character:c,rng:low});
 assert.equal(r.count,2);
 assert.equal(c.derived.hp,48);
});
test('Deckkrash uses the same forced-disconnect engine with full runner context',()=>{
 const c=runner(),targetState=net([ice('wisp')]),state=net([],{cyberdeck:{programs:['deckkrash'],rezzedPrograms:[],programRez:{}}});
 const seq=[.8,.1,0];let i=0;
 const r=resolveAttackProgram({state,programId:'deckkrash',interfaceRank:10,targetInterface:1,targetCharacter:c,targetState,rng:()=>seq[i++]??0});
 assert.equal(r.hit,true);
 assert.equal(r.unsafeJackOut.effectsApplied,true);
 assert.equal(targetState.jackedIn,false);
 assert.equal(c.derived.hp,49);
});
