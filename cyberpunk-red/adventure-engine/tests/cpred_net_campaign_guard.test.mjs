import test from 'node:test';
import assert from 'node:assert/strict';
import {netActionsForInterface,startNetTurn,spendNetAction,installVirus} from '../adapter/cpred_netrun.mjs';
test('NET budget only accepts valid ranks and integer action counters',()=>{
 assert.deepEqual(Array.from({length:10},(_,i)=>netActionsForInterface(i+1)),[2,2,2,3,3,3,4,4,4,5]);
 for(const rank of [-1,0,1.5,11,100,NaN]){assert.equal(netActionsForInterface(rank),0);const s={};startNetTurn(s,rank);assert.equal(s.actionsMax,0);assert.equal(spendNetAction(s),false);}
 for(const used of [-1,0.5,2,3])assert.equal(spendNetAction({actionsMax:2,actionsUsed:used}),false);
});
test('Virus rejects invalid and conflicting drafts without consuming actions; resumes after JSON reload',()=>{
 const s={floors:[{type:'root'}],currentFloor:0,actionsMax:3,actionsUsed:0,turn:1};
 const req={dv:6,requiredActions:2,effect:'test effect'};
 for(const wrong of [{...req,dv:5},{...req,requiredActions:0},{...req,effect:''}]){
  const before=JSON.stringify(s);assert.equal(installVirus(s,4,wrong,()=>0.5).ok,false);assert.equal(JSON.stringify(s),before);
 }
 assert.equal(installVirus(s,4,req,()=>0.5).complete,false);assert.equal(s.actionsUsed,1);
 const before=JSON.stringify(s);assert.equal(installVirus(s,4,{...req,effect:'different'},()=>0.5).reason,'virus-draft-mismatch');assert.equal(JSON.stringify(s),before);
 const resumed=JSON.parse(before);assert.equal(installVirus(resumed,4,req,()=>0.5).success,true);
 assert.equal(resumed.actionsUsed,2);assert.equal(resumed.viruses.length,1);assert.equal(resumed.virusDraft,undefined);
});

import {zapCurrent,slideCurrent,safeJackOut,unsafeJackOut,resolveCurrentBlackIceTurn} from '../adapter/cpred_netrun.mjs';
const ice=(id='wisp',rez=1)=>({id,iceId:'wisp',rez,maxRez:15,defense:2,perception:4,active:true,encountered:true,slid:false});
test('multiple ICE on a floor cannot skip the next surviving instance',()=>{
 const f={type:'blackIce',iceInstances:[ice('a'),ice('b'),ice('c')],activeIceIndex:0};
 const s={jackedIn:true,currentFloor:0,floors:[f,{type:'root'}],actionsMax:5,actionsUsed:0};
 const seq=[0.8,0.2,0.5];const out=zapCurrent(s,10,()=>seq.shift()??0.5);
 assert.equal(out.hit,true);assert.equal(f.iceInstances[0].rez,0);assert.equal(f.activeIceIndex,1);assert.equal(s.currentFloor,0);assert.equal(f.iceInstances[2].rez,1);
 const seq2=[0.8,0.2];assert.equal(slideCurrent(s,10,()=>seq2.shift()??0.5).success,true);assert.equal(f.activeIceIndex,2);assert.equal(s.currentFloor,0);
});
test('jackout honors lock, clears transient state and retains installed program',()=>{
 const s={jackedIn:true,turn:1,safeJackOutLockedUntilTurn:2,currentFloor:0,actionsMax:2,actionsUsed:1,floors:[{type:'blackIce',iceInstances:[ice()],activeIceIndex:0}],cyberdeck:{programs:['shield'],rezzedPrograms:['shield']},virusDraft:{spent:1}};
 const before=JSON.stringify(s);assert.equal(safeJackOut(s).reason,'jackout-locked');assert.equal(JSON.stringify(s),before);
 s.turn=2;assert.equal(safeJackOut(s).ok,true);assert.equal(s.jackedIn,false);assert.equal(s.actionsMax,0);assert.equal(s.virusDraft,undefined);assert.deepEqual(s.cyberdeck.programs,['shield']);assert.deepEqual(s.cyberdeck.rezzedPrograms,[]);assert.equal(s.floors[0].iceInstances[0].encountered,false);
});
test('unsafe jackout detects active floor ICE even without a legacy list',()=>{
 const s={jackedIn:true,floors:[{type:'blackIce',iceInstances:[ice('a'),{...ice('b'),slid:true},ice('c',0)]}],currentFloor:0};
 assert.equal(unsafeJackOut(s).count,1);assert.equal(s.jackedIn,false);assert.equal(s.activeBlackIce.length,0);
});
test('ICE cannot attack twice in the same persisted turn or after disconnect',()=>{
 const f={type:'blackIce',...ice('wisp',15)};
 let s={jackedIn:true,currentFloor:0,floors:[f],turn:1};const c={derived:{hp:35},campaignState:{}};
 const args={state:s,character:c,interfaceRank:1,rng:()=>0.5};
 assert.equal(resolveCurrentBlackIceTurn(args).ok,true);const hp=c.derived.hp;
 s=JSON.parse(JSON.stringify(s));assert.equal(resolveCurrentBlackIceTurn({...args,state:s}).reason,'black-ice-turn-already-resolved');assert.equal(c.derived.hp,hp);
 s.jackedIn=false;assert.equal(resolveCurrentBlackIceTurn({...args,state:s}).ok,false);
});

import {pathfinder,backdoor,advanceFloor,applyBlackIceEffect,activateProgram} from '../adapter/cpred_netrun.mjs';
test('NET boosters only affect their installed and rezzed checks',()=>{
 const s={currentFloor:0,floors:[{type:'password',dv:8},{type:'root'}],actionsMax:3,actionsUsed:0,cyberdeck:{programs:['worm','see_ya'],rezzedPrograms:['worm','see_ya']}};
 assert.equal(pathfinder(s,2,()=>0.5).check,10);
 assert.equal(backdoor(s,2,()=>0.5).success,true);
 const noBoost={currentFloor:0,floors:[{type:'password',dv:8}],actionsMax:2,actionsUsed:0,cyberdeck:{programs:[],rezzedPrograms:['worm']}};
 assert.equal(backdoor(noBoost,2,()=>0.5).success,false);
});
test('ICE effects respect Shield and Armor, and destroyed programs cannot remain rezzed',()=>{
 const c={derived:{hp:40},campaignState:{}},s={cyberdeck:{programs:['shield','armor'],rezzedPrograms:['shield','armor'],programRez:{shield:7,armor:7}}};
 const first=applyBlackIceEffect({character:c,state:s,iceId:'wisp',rng:()=>0.99});
 assert.equal(first.brainDamage,0);assert.equal(first.blockedBy,'shield');assert.equal(c.derived.hp,40);
 const next=applyBlackIceEffect({character:c,state:s,iceId:'wisp',rng:()=>0.99});
 assert.equal(next.brainDamage,2);assert.equal(c.derived.hp,38);assert.equal(c.hp,38);
 applyBlackIceEffect({character:c,state:s,iceId:'asp',rng:()=>0.99});
 assert.deepEqual(s.cyberdeck.programs,['shield']);assert.deepEqual(s.cyberdeck.rezzedPrograms,[]);assert.equal(s.cyberdeck.programRez.armor,undefined);
});
test('Slide penalty, once per turn and depth locks are enforced before spending',()=>{
 const f={type:'blackIce',...ice('wisp',15)},s={jackedIn:true,currentFloor:0,floors:[f,{type:'root'}],actionsMax:5,actionsUsed:0,turn:1,slidePenalty:2};
 assert.equal(slideCurrent(s,4,()=>0.5).success,false);
 assert.equal(slideCurrent(s,4,()=>0.5).reason,'slide-already-used-this-turn');assert.equal(s.actionsUsed,1);
 startNetTurn(s,4);s.depthLockedUntilTurn=3;assert.equal(slideCurrent(s,4,()=>0.5).reason,'depth-locked');assert.equal(s.actionsUsed,0);
 assert.equal(advanceFloor({...s,floors:[{type:'file'},{type:'root'}]}),false);
});
test('attacker program cannot be activated without a target',()=>{
 const s={actionsMax:2,actionsUsed:0,cyberdeck:{programs:['sword'],rezzedPrograms:[]}};
 assert.equal(activateProgram(s,'sword').reason,'attacker-requires-target');assert.equal(s.actionsUsed,0);
});
