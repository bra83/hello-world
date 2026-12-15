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
