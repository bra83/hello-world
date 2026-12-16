import test from 'node:test';
import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
const source = process.env.CPRED_TEST_PACKAGED_BRIDGE || new URL('../../mobile-r573/overlay/app/src/main/assets/web/core_bridge/barbara_host_bridge.js',import.meta.url);
const code = await readFile(source,'utf8');
const {BarbaraHostBridge} = await import('data:text/javascript;base64,'+Buffer.from(code).toString('base64'));
for (const method of ['saveCharacter','commitMechanic']) {
  for (const [name, reply, expected] of [
    ['valid', {ok:true,stateVersion:12},12],
    ['older receipt', {ok:true,stateVersion:3},10],
    ['replay', {ok:true,replayed:true,stateVersion:12},10],
    ['null', {ok:true,stateVersion:null},10],
    ['fraction', {ok:true,stateVersion:10.5},10],
    ['string', {ok:true,stateVersion:'12'},10],
    ['missing version', {ok:true},10],
    ['failed save', {ok:false,stateVersion:12},10],
    ['unsafe integer', {ok:true,stateVersion:Number.MAX_SAFE_INTEGER+1},10],
  ]) test(method+' '+name,async()=>{
    const c={characterId:'test',stateVersion:10};
    const host={characters:{upsert:async()=>reply},world:{commitMechanic:async()=>reply}};
    const bridge=new BarbaraHostBridge(host);
    const result=await (method==='saveCharacter'?bridge.saveCharacter(c):bridge.commitMechanic('test',c));
    assert.equal(c.stateVersion,expected);
    assert.equal(result,reply);
  });
  test(method+' delayed response cannot lower locally advanced revision',async()=>{
    const c={characterId:'test',stateVersion:10};
    let finish;
    const pending=new Promise(resolve=>finish=resolve);
    const bridge=new BarbaraHostBridge({characters:{upsert:()=>pending},world:{commitMechanic:()=>pending}});
    const result=method==='saveCharacter'?bridge.saveCharacter(c):bridge.commitMechanic('test',c);
    c.stateVersion=15;
    finish({ok:true,stateVersion:12});
    await result;
    assert.equal(c.stateVersion,15);
  });
}


test('token binding carries revision and synchronizes committed changed assets',async()=>{
  const c={characterId:'a',stateVersion:10,assets:{tokenDataUrl:'fixture'}};
  let payload;
  const bridge=new BarbaraHostBridge({vtt:{bindEntityToken:async value=>{payload=value;return {ok:true,stateVersion:11,changed:true}}}});
  const result=await bridge.bindToken(c);
  assert.deepEqual(payload,{entityId:'a',tokenDataUrl:'fixture',portraitDataUrl:undefined,stateVersion:10});
  assert.equal(c.stateVersion,11);
  assert.equal(result.changed,true);
});
for(const [label,response] of [
  ['stale',{ok:true,stateVersion:8}],['replay',{ok:true,replayed:true,stateVersion:20}],
  ['failure',{ok:false,stateVersion:20}],['null',{ok:true,stateVersion:null}]
]) test('token binding does not accept '+label,async()=>{
  const c={characterId:'a',stateVersion:10};
  const bridge=new BarbaraHostBridge({vtt:{bindEntityToken:async()=>response}});
  await bridge.bindToken(c);
  assert.equal(c.stateVersion,10);
});
test('save, unchanged bind, next save and second character share the same CAS contract',async()=>{
  const rows=new Map();
  const host={
    characters:{upsert:async(id,c)=>{
      const prior=rows.get(id);
      if(prior&&c.stateVersion!==prior.stateVersion)return{ok:false,reason:'CAS_STATE_VERSION_CONFLICT'};
      const stateVersion=(prior?.stateVersion||0)+1;
      rows.set(id,structuredClone({...c,stateVersion}));
      return {ok:true,stateVersion};
    }},
    vtt:{bindEntityToken:async p=>{
      const current=rows.get(p.entityId);
      if(p.stateVersion!==current.stateVersion)return{ok:false,reason:'CAS_STATE_VERSION_CONFLICT'};
      assert.equal(p.tokenDataUrl,current.assets.tokenDataUrl);
      return{ok:true,stateVersion:current.stateVersion,changed:false};
    }}
  };
  const bridge=new BarbaraHostBridge(host);
  const first={characterId:'a',assets:{tokenDataUrl:'a'}};
  assert.equal((await bridge.saveCharacter(first)).ok,true);
  assert.equal((await bridge.bindToken(first)).ok,true);
  assert.equal(first.stateVersion,1);
  assert.equal((await bridge.saveCharacter(first)).ok,true);
  assert.equal(first.stateVersion,2);
  assert.equal((await bridge.saveCharacter({characterId:'b',assets:{tokenDataUrl:'b'}})).ok,true);
  assert.equal(rows.size,2);
});
