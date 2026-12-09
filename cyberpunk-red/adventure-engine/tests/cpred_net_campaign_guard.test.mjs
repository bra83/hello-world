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
