import test from 'node:test';
import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { readFile } from 'node:fs/promises';

// The candidate regression runs this same suite against the reviewed repository
// adapter and the exact Android source overlay, without changing the APK.
const url=process.env.CPRED_COMBAT_ADAPTER_PATH
 ? pathToFileURL(process.env.CPRED_COMBAT_ADAPTER_PATH)
 : new URL('../adapter/cpred_combat.js',import.meta.url);
const src=await readFile(url,'utf8');
const {
 rangeDv,rollD10Critical,applyArmor,rollDamage,resolveSingleShot,resolveRofAttack,
 resolveAutofire,resolveSuppressiveFire,resolveCoverAttack,resolveExplosiveDamage,
 resolveMeleeAttack,resolveDeathSave,woundState,woundPenalty
}=await import('data:text/javascript;base64,'+Buffer.from(src).toString('base64'));
const rng=(...v)=>{let i=0;return ()=>{assert.ok(i<v.length,'Unexpected random draw '+i);return v[i++]}};
const constant=v=>()=>v;

test('candidate combat: exact pistol DV boundaries and equality is failure',()=>{
 const expected=[[0,13],[6,13],[6.01,15],[12,15],[12.01,20],[25,20],[25.01,25],[50,25],[50.01,30],[100,30],[100.01,30],[200,30],[200.01,null],[801,null]];
 for(const [dist,dv] of expected)assert.equal(rangeDv('pistol',dist),dv,'distance '+dist);
 for(const [roll,hit] of [[.35,false],[.45,false],[.55,true]]){
  const r=resolveSingleShot({ref:6,skill:4,distance:7,weapon:'mediumPistol',rng:constant(roll)});
  assert.equal(r.dv,15);assert.equal(r.hit,hit);
 }
});
test('candidate combat: natural 1 and 10 have exactly one extra d10',()=>{
 assert.deepEqual(rollD10Critical(rng(.95,.95)),{first:10,extra:10,total:20,kind:'critical-success'});
 assert.deepEqual(rollD10Critical(rng(.01,.01)),{first:1,extra:1,total:0,kind:'critical-failure'});
 assert.deepEqual(rollD10Critical(rng(.01,.95)),{first:1,extra:10,total:-9,kind:'critical-failure'});
});
test('candidate combat: explicit checklist head/body SP and absorbed critical boundaries',()=>{
 assert.deepEqual(applyArmor({damage:11,sp:11,hp:40}),{penetration:0,directDamage:0,newHp:40,newSp:11,ablated:false,criticalBonus:0});
 assert.equal(applyArmor({damage:14,sp:11,hp:40}).newHp,37);
 assert.equal(applyArmor({damage:14,sp:11,hp:40}).newSp,10);
 const head=applyArmor({damage:14,sp:11,hp:40,head:true});
 assert.equal(head.newHp,34);assert.equal(head.newSp,10);
 const crit=applyArmor({damage:12,sp:15,hp:40,critical:true});
 assert.equal(crit.newHp,35);assert.equal(crit.newSp,15);assert.equal(crit.ablated,false);
 for(const n of [0,1,2,3]){const d=rollDamage(3,rng(...Array.from({length:3},(_,i)=>i < n ? .95 : .4)));assert.equal(d.critical,n>=2)}
});
test('candidate combat: ROF spends ammo on misses, stops at available ammo and applies sequential SP',()=>{
 const args={ref:6,skill:4,distance:6,weapon:'mediumPistol',targetSp:7,targetHp:35};
 const full=resolveRofAttack({...args,ammoAvailable:2,rng:rng(.45,.55,.55,.45,.55,.55)});
 assert.equal(full.hits,2);assert.equal(full.ammoSpent,2);assert.equal(full.targetHp,32);assert.equal(full.targetSp,5);
 const partial=resolveRofAttack({...args,ammoAvailable:1,rng:rng(.45,.55,.55)});
 assert.equal(partial.ammoSpent,1);assert.equal(partial.targetHp,34);assert.equal(partial.targetSp,6);
 const missed=resolveRofAttack({...args,ammoAvailable:2,rng:rng(.15,.15)});
 assert.equal(missed.hits,0);assert.equal(missed.ammoSpent,2);assert.equal(missed.targetHp,35);assert.equal(missed.targetSp,7);
 const empty=resolveRofAttack({...args,ammoAvailable:0,rng:rng()});
 assert.equal(empty.ok,false);assert.equal(empty.ammoSpent,0);
});
test('candidate combat: Autofire own table, margin cap, 10 rounds and armor after multiplier',()=>{
 const r=resolveAutofire({ref:8,autofireSkill:6,distance:12,weapon:'smg',targetSp:11,targetHp:40,rng:rng(.85,.55,.55)});
 assert.equal(r.dv,17);assert.equal(r.attack,23);assert.equal(r.multiplier,3);assert.equal(r.ammoCost,10);
 assert.equal(r.rawDamage,24);assert.equal(r.armor.newHp,27);assert.equal(r.armor.newSp,10);
 const tie=resolveAutofire({ref:7,autofireSkill:5,distance:12,weapon:'smg',rng:rng(.45)});
 assert.equal(tie.hit,false);assert.equal(tie.ammoCost,10);
});
test('candidate combat: suppression filters covered, out-of-range and non-foot targets; ties defend',()=>{
 const targets=[{id:'open',distance:25,will:2,concentration:2},{id:'covered',distance:12,inCover:true},{id:'far',distance:25.1},{id:'vehicle',distance:12,onFoot:false},{id:'no-los',distance:12,inLos:false},{id:'tie',distance:12,will:8,concentration:6}];
 const r=resolveSuppressiveFire({ref:8,autofireSkill:6,targets,rng:constant(.45)});
 assert.equal(r.ammoCost,10);assert.equal(r.targets[0].forcedToCover,true);
 for(const t of r.targets.slice(1,5)){assert.equal(t.eligible,false);assert.equal(t.forcedToCover,false)}
 assert.equal(r.targets[5].eligible,true);assert.equal(r.targets[5].forcedToCover,false);
});
test('candidate combat: destructible cover and explosion propagation for supplied in-area targets',()=>{
 const c=resolveCoverAttack({ref:8,skill:6,distance:6,weapon:'mediumPistol',coverHp:7,ammoAvailable:2,rng:rng(.45,.55,.55)});
 assert.equal(c.destroyed,true);assert.equal(c.ammoSpent,1);assert.equal(c.newCoverHp,0);
 const blast=resolveExplosiveDamage({damageDice:6,targets:[{id:'protected',coverHp:25,hp:40,sp:11},{id:'exposed',coverHp:24,hp:40,sp:11},{id:'uncovered',hp:40,sp:11}],rng:constant(.55)});
 assert.equal(blast.damage.total,24);
 assert.equal(blast.targets[0].protectedByCover,true);assert.equal(blast.targets[0].cover.newCoverHp,1);
 assert.equal(blast.targets[1].armor.newHp,27);assert.equal(blast.targets[2].armor.newHp,27);
 // Target selection by actual coordinates belongs to the UI, not this helper.
});
test('candidate combat: melee halves odd SP rounded up; brawling uses full SP',()=>{
 const args={dex:8,skill:6,damageDice:2,targetDex:4,targetEvasion:2,targetSp:11,targetHp:40};
 const melee=resolveMeleeAttack({...args,rng:rng(.45,.45,.55,.55)});
 assert.equal(melee.armor.effectiveSp,6);assert.equal(melee.armor.newHp,38);assert.equal(melee.armor.newSp,10);
 const brawl=resolveMeleeAttack({...args,brawling:true,rng:rng(.45,.45,.55,.55)});
 assert.equal(brawl.armor.effectiveSp,11);assert.equal(brawl.armor.newHp,40);assert.equal(brawl.armor.newSp,11);
});
test('candidate combat: exact wound and death save boundaries',()=>{
 assert.equal(woundState(20,40),'Lightly Wounded');
 assert.equal(woundState(19,40),'Seriously Wounded');
 assert.equal(woundState(0,40),'Mortally Wounded');
 assert.equal(woundPenalty(0,40).deathSave,true);
 assert.equal(resolveDeathSave({body:8,rng:rng(.65)}).success,true);
 assert.equal(resolveDeathSave({body:8,rng:rng(.75)}).success,false);
 const accumulated=resolveDeathSave({body:8,penalty:2,rng:rng(.55)});
 assert.equal(accumulated.total,8);assert.equal(accumulated.success,false);assert.equal(accumulated.nextPenalty,3);
});
