import test from 'node:test';
import assert from 'node:assert/strict';
import {pathToFileURL} from 'node:url';
import {resolve} from 'node:path';
const src=process.env.CPRED_ANDROID_ATLAS||'build-source/android/app/src/main/assets/web/app/atlas.js';
const {NightCityAtlas}=await import(pathToFileURL(resolve(src)));
globalThis.requestAnimationFrame=fn=>{setImmediate(()=>fn(performance.now()+5000));return 1};
const events=[];
globalThis.document={dispatchEvent:e=>events.push(e.type)};
globalThis.CustomEvent=class {constructor(type,{detail}={}){this.type=type;this.detail=detail}};
function fixture(accepted=true){
 const c={characterId:'a',stateVersion:10,worldPosition:{atlasId:'night-city-2045',mode:'street',x:.2,y:.3}};
 const original=structuredClone(c.worldPosition),logs=[],requests=[];
 const bridge={saveCharacter:async()=>{throw Error('existing durable ficha must not be bootstrapped')},
  moveCharacter:async(id,p)=>{requests.push([id,p]);assert.deepEqual(c.worldPosition,original);return accepted?{ok:true,worldPosition:{...p}}:{ok:false,reason:'CAS_STATE_VERSION_CONFLICT'}}};
 const a=new NightCityAtlas({bridge,getCharacter:()=>c,toast:t=>logs.push(t)});
 Object.assign(a,{route:[[1,1],[2,2]],gridToNorm:([x,y])=>({x:x/10,y:y/10}),nearestDistrict:()=>({name:'fixture',code:'A'}),renderRoute(){},renderToken(){if(this.motionCharacter)assert.deepEqual(c.worldPosition,original)},updatePoiDetail(){}});
 return {a,c,original,logs,requests};
}
test('route does not mutate ficha or re-save bootstrap during animation; rejection emits no travel',async()=>{
 events.length=0;const {a,c,original,logs,requests}=fixture(false);
 assert.equal(await a.animateRoute(),false);
 assert.deepEqual(c.worldPosition,original);assert.equal(requests.length,1);assert.deepEqual(events,[]);assert.match(logs.at(-1),/CAS/);assert.equal(a.routeAnim,0);
});
test('route publishes only committed destination and travel event',async()=>{
 events.length=0;const {a,c,requests}=fixture(true);
 assert.equal(await a.animateRoute(),true);
 assert.equal(c.worldPosition.x,.2);assert.equal(c.worldPosition.y,.2);assert.equal(requests.length,1);assert.deepEqual(events,['barbara:travel']);
});
test('scene movement rejected by host cannot save exploration or emit scene movement',async()=>{
 events.length=0;const c={characterId:'a',stateVersion:12,worldPosition:{mode:'interior',sceneId:'x',local:{x:.1,y:.1}}},prior=structuredClone(c.worldPosition);
 const a=new NightCityAtlas({bridge:{moveSceneCharacter:async()=>{assert.deepEqual(c.worldPosition,prior);return {ok:false,reason:'CAS'}}},getCharacter:()=>c,toast:()=>{}});
 Object.assign(a,{currentScene:{id:'x',entry:{x:.1,y:.1}},snapScenePoint:(x,y)=>({x,y}),sceneCellFromNorm:p=>[p.x,p.y],sceneNormFromCell:([x,y])=>({x,y}),sceneAStar:()=>[[.1,.1],[.2,.2]],characterFootprint:()=>({w:1,h:1}),renderScenePath(){},renderSceneToken(){assert.deepEqual(c.worldPosition,prior)},render(){},persistSceneExploration(){throw Error('must not save')},revealAroundPlayer(){throw Error('must not reveal')}});
 assert.equal(await a.moveSceneToNormalized(.2,.2),false);assert.deepEqual(c.worldPosition,prior);assert.deepEqual(events,[]);assert.equal(a.routeAnim,0);
});
test('exit rejection preserves scene and does not dispatch exit',async()=>{
 events.length=0;const c={characterId:'a',worldPosition:{mode:'interior',sceneId:'x'}};
 const a=new NightCityAtlas({bridge:{exitScene:async()=>({ok:false,reason:'CAS'})},getCharacter:()=>c,toast:()=>{}});
 a.mode='scene';a.currentScene={id:'x'};
 await a.exitScene();assert.equal(a.mode,'scene');assert.equal(a.currentScene.id,'x');assert.deepEqual(events,[]);
});
